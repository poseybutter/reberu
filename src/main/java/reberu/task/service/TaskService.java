package reberu.task.service;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import reberu.core.access.AccessLevel;
import reberu.core.access.AccessRecheck;
import reberu.core.access.MembershipDirectory;
import reberu.core.access.MembershipDirectory.Role;
import reberu.core.access.TeamContext;
import reberu.core.account.AccountProfile;
import reberu.core.account.Accounts;
import reberu.core.audit.ActivityEntry;
import reberu.core.audit.ActivityLogs;
import reberu.core.support.CursorCodec;
import reberu.core.support.CursorPage;
import reberu.core.support.ErrorCode;
import reberu.core.support.FieldReason;
import reberu.core.support.FieldViolation;
import reberu.core.support.ReberuException;
import reberu.core.support.RichText;
import reberu.core.support.SupportedDates;
import reberu.core.support.Uuids;
import reberu.core.tenancy.TeamFields;
import reberu.core.tenancy.TeamFields.CustomField;
import reberu.core.tenancy.TeamFields.Kind;
import reberu.core.tenancy.TeamLabels;
import reberu.core.tenancy.TeamLabels.Label;
import reberu.core.tenancy.TeamLocks;
import reberu.project.Projects;
import reberu.task.TaskCompleted;
import reberu.task.TaskDeleted;
import reberu.task.TaskPriority;
import reberu.task.TaskReopened;
import reberu.task.TaskState;
import reberu.task.entity.Task;
import reberu.task.entity.Task.Details;
import reberu.task.entity.TaskFieldValue;
import reberu.task.entity.TaskItem;
import reberu.task.entity.TaskItem.Line;
import reberu.task.entity.TaskLabelLink;
import reberu.task.repository.TaskFieldValueRepository;
import reberu.task.repository.TaskItemRepository;
import reberu.task.repository.TaskLabelLinkRepository;
import reberu.task.repository.TaskRepository;

public class TaskService {

    public static final int DEFAULT_LIMIT = 20;
    public static final int MAX_LIMIT = 100;

    static final String CREATED = "TASK_CREATED";
    static final String CHANGED = "TASK_CHANGED";
    static final String STATE_CHANGED = "TASK_STATE_CHANGED";
    static final String DELETED = "TASK_DELETED";

    private static final String TARGET = "TASK";
    private static final Pattern INVISIBLE = Pattern.compile("[\\p{Cc}\\p{Cf}\\p{Cs}\\p{Co}\\p{Cn}\\p{Zl}\\p{Zp}]");

    private final TaskRepository tasks;
    private final TaskItemRepository items;
    private final TaskLabelLinkRepository labelLinks;
    private final TaskFieldValueRepository values;
    private final Projects projects;
    private final TeamLocks teamLocks;
    private final AccessRecheck recheck;
    private final TeamFields teamFields;
    private final TeamLabels teamLabels;
    private final MembershipDirectory directory;
    private final Accounts accounts;
    private final ActivityLogs activityLogs;
    private final ApplicationEventPublisher events;
    private final CursorCodec cursors;
    private final JdbcClient jdbc;
    private final TaskProperties properties;
    private final Clock clock;

    TaskService(TaskRepository tasks, TaskItemRepository items, TaskLabelLinkRepository labelLinks,
            TaskFieldValueRepository values, Projects projects, TeamLocks teamLocks, AccessRecheck recheck,
            TeamFields teamFields, TeamLabels teamLabels, MembershipDirectory directory, Accounts accounts,
            ActivityLogs activityLogs, ApplicationEventPublisher events, CursorCodec cursors, JdbcClient jdbc,
            TaskProperties properties, Clock clock) {
        this.tasks = tasks;
        this.items = items;
        this.labelLinks = labelLinks;
        this.values = values;
        this.projects = projects;
        this.teamLocks = teamLocks;
        this.recheck = recheck;
        this.teamFields = teamFields;
        this.teamLabels = teamLabels;
        this.directory = directory;
        this.accounts = accounts;
        this.activityLogs = activityLogs;
        this.events = events;
        this.cursors = cursors;
        this.jdbc = jdbc;
        this.properties = properties;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public CursorPage<TaskSummary> list(UUID teamId, UUID accountId, Filter filter, String cursor, int limit) {
        String scope = "tasks:" + teamId + ":" + filter.state() + ":" + filter.assigneeId() + ":"
                + filter.projectId() + ":" + filter.priority() + ":" + filter.mine() + ":" + filter.dueFrom() + ":"
                + filter.dueTo();
        List<FieldViolation> unsupported = new ArrayList<>();
        checkSupported(unsupported, "dueFrom", filter.dueFrom());
        checkSupported(unsupported, "dueTo", filter.dueTo());
        if (!unsupported.isEmpty()) {
            throw new ReberuException(ErrorCode.INVALID_REQUEST, unsupported);
        }
        if (filter.dueFrom() != null && filter.dueTo() != null && filter.dueFrom().isAfter(filter.dueTo())) {
            throw new ReberuException(ErrorCode.INVALID_REQUEST,
                    List.of(new FieldViolation("dueTo", FieldReason.NOT_ALLOWED_VALUE)));
        }
        Position after = cursor == null ? null : Position.of(cursors.decode(scope, cursor));
        StringBuilder sql = new StringBuilder("""
                SELECT t.id, t.title, t.project_id, t.assignee_id, t.priority, t.state, t.start_date, t.due_date,
                       t.important, t.version, t.created_at,
                       (SELECT COUNT(*) FROM task_item i
                        WHERE i.team_id = t.team_id AND i.task_id = t.id AND i.deleted_at IS NULL) AS item_count,
                       (SELECT COUNT(*) FROM task_item i
                        WHERE i.team_id = t.team_id AND i.task_id = t.id AND i.deleted_at IS NULL
                          AND i.done = :done) AS done_count,
                       (SELECT COALESCE(SUM(i.effort_minutes), 0) FROM task_item i
                        WHERE i.team_id = t.team_id AND i.task_id = t.id AND i.deleted_at IS NULL) AS effort_total
                FROM task t
                WHERE t.team_id = :team AND t.deleted_at IS NULL
                """);
        if (filter.state() != null) {
            sql.append(" AND t.state = :state");
        }
        if (filter.assigneeId() != null) {
            sql.append(" AND t.assignee_id = :assignee");
        }
        if (filter.mine()) {
            sql.append(" AND t.assignee_id = :account");
        }
        if (filter.projectId() != null) {
            sql.append(" AND t.project_id = :project");
        }
        if (filter.priority() != null) {
            sql.append(" AND t.priority = :priority");
        }
        if (filter.dueFrom() != null) {
            sql.append(" AND t.due_date >= :dueFrom");
        }
        if (filter.dueTo() != null) {
            sql.append(" AND t.due_date <= :dueTo");
        }
        if (after != null) {
            sql.append(" AND (t.created_at < :afterAt OR (t.created_at = :afterAt AND t.id < :afterId))");
        }
        sql.append(" ORDER BY t.created_at DESC, t.id DESC LIMIT :limit");
        JdbcClient.StatementSpec statement = jdbc.sql(sql.toString())
                .param("team", teamId.toString())
                .param("done", true)
                .param("limit", limit + 1);
        if (filter.state() != null) {
            statement = statement.param("state", filter.state().name());
        }
        if (filter.assigneeId() != null) {
            statement = statement.param("assignee", filter.assigneeId().toString());
        }
        if (filter.mine()) {
            statement = statement.param("account", accountId.toString());
        }
        if (filter.projectId() != null) {
            statement = statement.param("project", filter.projectId().toString());
        }
        if (filter.priority() != null) {
            statement = statement.param("priority", filter.priority().name());
        }
        if (filter.dueFrom() != null) {
            statement = statement.param("dueFrom", filter.dueFrom());
        }
        if (filter.dueTo() != null) {
            statement = statement.param("dueTo", filter.dueTo());
        }
        if (after != null) {
            statement = statement.param("afterAt", after.at()).param("afterId", after.id());
        }
        List<Row> rows = statement.query((rs, rowNum) -> {
            String assignee = rs.getString("assignee_id");
            return new Row(rs.getString("id"), rs.getString("title"), UUID.fromString(rs.getString("project_id")),
                    assignee == null ? null : UUID.fromString(assignee),
                    TaskPriority.valueOf(rs.getString("priority")), TaskState.valueOf(rs.getString("state")),
                    rs.getObject("start_date", LocalDate.class), rs.getObject("due_date", LocalDate.class),
                    rs.getBoolean("important"), rs.getInt("done_count"), rs.getInt("item_count"),
                    rs.getInt("effort_total"), rs.getInt("version"), rs.getObject("created_at", LocalDateTime.class));
        }).list();
        List<Row> page = rows.size() > limit ? rows.subList(0, limit) : rows;
        Map<UUID, AccountProfile> profiles = accounts.profiles(page.stream().map(Row::assigneeId)
                .filter(Objects::nonNull).toList());
        Map<UUID, String> projectNames = projects.names(teamId, page.stream().map(Row::projectId)
                .distinct().toList());
        List<TaskSummary> summaries = page.stream().map(row -> new TaskSummary(UUID.fromString(row.id()),
                row.title(), row.projectId(), projectNames.get(row.projectId()), row.assigneeId(),
                displayName(profiles, row.assigneeId()), row.priority(), row.state(), row.startDate(),
                row.dueDate(), row.important(), row.itemsDone(), row.itemsTotal(), row.effortMinutes(),
                row.version())).toList();
        if (rows.size() <= limit) {
            return new CursorPage<>(summaries, null);
        }
        Row last = page.get(limit - 1);
        return new CursorPage<>(summaries, cursors.encode(scope, List.of(last.createdAt().toString(), last.id())));
    }

    @Transactional(readOnly = true)
    public TaskView get(UUID teamId, UUID taskId) {
        Task task = tasks.findByTeamIdAndIdAndDeletedAtIsNull(teamId, taskId).orElseThrow(TaskService::notFound);
        return view(task);
    }

    @Transactional
    public UUID create(TeamContext requested, TaskInput input) {
        TeamContext team = lock(requested);
        if (!manages(team) && !team.accountId().equals(input.assigneeId())) {
            throw forbidden();
        }
        Checked checked = check(team.teamId(), input, null, Set.of());
        Instant now = clock.instant();
        Task task = Task.create(Uuids.v7(), team.teamId(), team.accountId(), checked.details(), now);
        tasks.saveAndFlush(task);
        replaceItems(task, checked.lines(), now);
        replaceLabels(task, checked.labelIds(), now);
        replaceValues(task, checked.fields(), checked.values(), now);
        activityLogs.recordTeam(team.teamId(), new ActivityEntry(team.accountId(), CREATED, TARGET, task.id(), null,
                null));
        return task.id();
    }

    @Transactional
    public TaskView update(TeamContext requested, UUID taskId, Integer version, TaskInput input) {
        TeamContext team = lock(requested);
        Task task = writable(team, taskId);
        if (version == null || version != task.version()) {
            throw new ReberuException(ErrorCode.VERSION_CONFLICT);
        }
        if (!manages(team) && !team.accountId().equals(input.assigneeId())) {
            throw forbidden();
        }
        Set<UUID> linked = currentLabelIds(task);
        Checked checked = check(team.teamId(), input, task, linked);
        Instant now = clock.instant();
        List<String> changed = changes(task.details(), checked.details());
        if (replaceItems(task, checked.lines(), now)) {
            changed.add("items");
        }
        if (replaceLabels(task, checked.labelIds(), now)) {
            changed.add("labelIds");
        }
        if (replaceValues(task, checked.fields(), checked.values(), now)) {
            changed.add("fields");
        }
        if (!changed.isEmpty()) {
            task.change(checked.details(), now);
            tasks.saveAndFlush(task);
            activityLogs.recordTeam(team.teamId(), new ActivityEntry(team.accountId(), CHANGED, TARGET, taskId,
                    null, String.join(";", changed)));
        }
        return view(task);
    }

    @Transactional
    public TaskView changeState(TeamContext requested, UUID taskId, TaskState next) {
        TeamContext team = lock(requested);
        Task task = writable(team, taskId);
        TaskState previous = task.state();
        if (task.moveTo(next, clock.instant())) {
            tasks.saveAndFlush(task);
            activityLogs.recordTeam(team.teamId(), new ActivityEntry(team.accountId(), STATE_CHANGED, TARGET,
                    taskId, previous.name(), next.name()));
            if (next == TaskState.DONE) {
                events.publishEvent(new TaskCompleted(team.orgId(), team.teamId(), taskId, task.assigneeId(),
                        task.priority(), task.version()));
            }
            else if (previous == TaskState.DONE) {
                events.publishEvent(new TaskReopened(team.orgId(), team.teamId(), taskId, task.version()));
            }
        }
        return view(task);
    }

    @Transactional
    public void delete(TeamContext requested, UUID taskId) {
        TeamContext team = lock(requested);
        Task task = writable(team, taskId);
        task.delete(clock.instant());
        tasks.saveAndFlush(task);
        activityLogs.recordTeam(team.teamId(), new ActivityEntry(team.accountId(), DELETED, TARGET, taskId, null,
                null));
        if (task.state() == TaskState.DONE) {
            events.publishEvent(new TaskDeleted(team.orgId(), team.teamId(), taskId, task.version()));
        }
    }

    private TeamContext lock(TeamContext requested) {
        teamLocks.lockActive(requested.orgId(), requested.teamId());
        return recheck.team(requested.orgId(), requested.teamId(), requested.accountId(), AccessLevel.TEAM_MEMBER);
    }

    private Task writable(TeamContext team, UUID taskId) {
        Task task = tasks.findForUpdate(team.teamId(), taskId).orElseThrow(TaskService::notFound);
        if (!manages(team) && !team.accountId().equals(task.assigneeId())) {
            throw forbidden();
        }
        return task;
    }

    private static boolean manages(TeamContext team) {
        return team.orgAdmin() || team.role() == Role.TEAM_ADMIN;
    }

    private Checked check(UUID teamId, TaskInput input, Task existing, Set<UUID> linked) {
        Projects.State projectState = null;
        if (input.projectId() != null) {
            projectState = projects.state(teamId, input.projectId()).orElseThrow(TaskService::notFound);
        }
        boolean assigneeChanged = existing == null || !Objects.equals(existing.assigneeId(), input.assigneeId());
        Role assigneeRole = null;
        if (assigneeChanged && input.assigneeId() != null) {
            assigneeRole = directory.activeTeamMembers(teamId, Set.of(input.assigneeId())).get(input.assigneeId());
            if (assigneeRole == null) {
                throw notFound();
            }
        }
        List<FieldViolation> violations = new ArrayList<>();
        String title = checkTitle(violations, input.title());
        String description = checkDescription(violations, input.description());
        if (input.projectId() == null) {
            violations.add(new FieldViolation("projectId", FieldReason.REQUIRED));
        }
        else if (projectState == Projects.State.ARCHIVED
                && (existing == null || !input.projectId().equals(existing.projectId()))) {
            violations.add(new FieldViolation("projectId", FieldReason.NOT_ALLOWED_VALUE));
        }
        if (assigneeChanged && (assigneeRole == Role.VIEWER
                || (existing != null && existing.state() == TaskState.DONE))) {
            violations.add(new FieldViolation("assigneeId", FieldReason.NOT_ALLOWED_VALUE));
        }
        LocalDate startDate = input.startDate() == null ? input.dueDate() : input.startDate();
        checkSupported(violations, "startDate", input.startDate());
        checkSupported(violations, "dueDate", input.dueDate());
        if (input.dueDate() == null) {
            violations.add(new FieldViolation("dueDate", FieldReason.REQUIRED));
        }
        else if (SupportedDates.supports(input.dueDate()) && SupportedDates.supports(startDate)
                && startDate.isAfter(input.dueDate())) {
            violations.add(new FieldViolation("dueDate", FieldReason.NOT_ALLOWED_VALUE));
        }
        List<Line> lines = checkItems(violations, input.items());
        Set<UUID> labelIds = checkLabels(violations, teamLabels.labels(teamId), input.labelIds(), linked);
        List<CustomField> fields = teamFields.fields(teamId, TeamFields.Target.TASK).stream()
                .filter(field -> !field.hidden())
                .toList();
        Map<UUID, String> fieldValues = checkFields(violations, fields, input.fields());
        if (!violations.isEmpty()) {
            throw new ReberuException(ErrorCode.INVALID_REQUEST, violations);
        }
        TaskPriority priority = input.priority() == null ? TaskPriority.NORMAL : input.priority();
        Details details = new Details(title, description, input.projectId(), input.assigneeId(), priority,
                startDate, input.dueDate(), Boolean.TRUE.equals(input.important()),
                Boolean.TRUE.equals(input.inReport()));
        return new Checked(details, lines, labelIds, fields, fieldValues);
    }

    private List<Line> checkItems(List<FieldViolation> violations, List<ItemInput> inputs) {
        if (inputs == null) {
            return List.of();
        }
        if (inputs.size() > properties.maxItems()) {
            violations.add(new FieldViolation("items", FieldReason.TOO_LONG));
            return List.of();
        }
        List<Line> lines = new ArrayList<>();
        Set<FieldReason> reasons = EnumSet.noneOf(FieldReason.class);
        for (ItemInput input : inputs) {
            if (input == null) {
                reasons.add(FieldReason.NOT_ALLOWED_VALUE);
                continue;
            }
            if (input.content() == null || input.content().isBlank()) {
                reasons.add(FieldReason.REQUIRED);
                continue;
            }
            String content = input.content().strip();
            FieldReason reason = textReason(content, TaskItem.CONTENT_MAX, false);
            if (reason != null) {
                reasons.add(reason);
                continue;
            }
            if (input.effortMinutes() == null) {
                reasons.add(FieldReason.REQUIRED);
                continue;
            }
            if (input.effortMinutes() < TaskItem.EFFORT_MIN || input.effortMinutes() > TaskItem.EFFORT_MAX) {
                reasons.add(FieldReason.NOT_ALLOWED_VALUE);
                continue;
            }
            lines.add(new Line(content, input.effortMinutes(), Boolean.TRUE.equals(input.done())));
        }
        if (!reasons.isEmpty()) {
            violations.add(new FieldViolation("items", reasons.iterator().next()));
        }
        return lines;
    }

    private static Set<UUID> checkLabels(List<FieldViolation> violations, List<Label> labels, List<UUID> inputs,
            Set<UUID> linked) {
        Map<UUID, Label> byId = new HashMap<>();
        labels.forEach(label -> byId.put(label.id(), label));
        Set<UUID> checked = new LinkedHashSet<>();
        boolean rejected = false;
        for (UUID labelId : inputs == null ? List.<UUID>of() : inputs) {
            Label label = labelId == null ? null : byId.get(labelId);
            if (label == null || (label.hidden() && !linked.contains(labelId))) {
                rejected = true;
                continue;
            }
            checked.add(labelId);
        }
        if (rejected) {
            violations.add(new FieldViolation("labelIds", FieldReason.NOT_ALLOWED_VALUE));
        }
        return checked;
    }

    private static void checkSupported(List<FieldViolation> violations, String field, LocalDate date) {
        if (date != null && !SupportedDates.supports(date)) {
            violations.add(new FieldViolation(field, FieldReason.NOT_ALLOWED_VALUE));
        }
    }

    private static Map<UUID, String> checkFields(List<FieldViolation> violations, List<CustomField> fields,
            List<FieldInput> inputs) {
        Map<UUID, CustomField> byId = new HashMap<>();
        fields.forEach(field -> byId.put(field.id(), field));
        Map<UUID, String> checked = new LinkedHashMap<>();
        Set<FieldReason> reasons = EnumSet.noneOf(FieldReason.class);
        Set<UUID> seen = new HashSet<>();
        Set<UUID> rejected = new HashSet<>();
        for (FieldInput input : inputs == null ? List.<FieldInput>of() : inputs) {
            CustomField field = input == null || input.fieldId() == null ? null : byId.get(input.fieldId());
            if (field == null) {
                reasons.add(FieldReason.NOT_ALLOWED_VALUE);
                continue;
            }
            if (!seen.add(field.id())) {
                reasons.add(FieldReason.DUPLICATE);
                continue;
            }
            String value = input.value() == null ? "" : unifyLineBreaks(input.value()).strip();
            if (value.isEmpty()) {
                continue;
            }
            FieldReason reason = textReason(value, TaskFieldValue.CONTENT_MAX, field.kind() == Kind.MEMO);
            if (reason != null) {
                reasons.add(reason);
                rejected.add(field.id());
                continue;
            }
            checked.put(field.id(), value);
        }
        for (CustomField field : fields) {
            if (field.required() && !checked.containsKey(field.id()) && !rejected.contains(field.id())) {
                reasons.add(FieldReason.REQUIRED);
            }
        }
        if (!reasons.isEmpty()) {
            violations.add(new FieldViolation("fields", reasons.iterator().next()));
        }
        return checked;
    }

    private static String checkTitle(List<FieldViolation> violations, String title) {
        if (title == null || title.isBlank()) {
            violations.add(new FieldViolation("title", FieldReason.REQUIRED));
            return null;
        }
        String stripped = title.strip();
        FieldReason reason = textReason(stripped, Task.TITLE_MAX, false);
        if (reason != null) {
            violations.add(new FieldViolation("title", reason));
        }
        return stripped;
    }

    private static String checkDescription(List<FieldViolation> violations, String description) {
        String sanitized = RichText.sanitize(description);
        if (sanitized != null && sanitized.codePointCount(0, sanitized.length()) > Task.DESCRIPTION_MAX) {
            violations.add(new FieldViolation("description", FieldReason.TOO_LONG));
        }
        return sanitized;
    }

    private static FieldReason textReason(String text, int max, boolean multiline) {
        if (text.codePointCount(0, text.length()) > max) {
            return FieldReason.TOO_LONG;
        }
        if (INVISIBLE.matcher(multiline ? text.replace("\n", "") : text).find()) {
            return FieldReason.INVALID_FORMAT;
        }
        return null;
    }

    private static String unifyLineBreaks(String text) {
        return text.replace("\r\n", "\n");
    }

    private static List<String> changes(Details before, Details after) {
        List<String> changed = new ArrayList<>();
        if (!before.title().equals(after.title())) {
            changed.add("title");
        }
        if (!Objects.equals(before.description(), after.description())) {
            changed.add("description");
        }
        if (!before.projectId().equals(after.projectId())) {
            changed.add("projectId");
        }
        if (!Objects.equals(before.assigneeId(), after.assigneeId())) {
            changed.add("assigneeId");
        }
        if (before.priority() != after.priority()) {
            changed.add("priority");
        }
        if (!before.startDate().equals(after.startDate())) {
            changed.add("startDate=" + after.startDate());
        }
        if (!before.dueDate().equals(after.dueDate())) {
            changed.add("dueDate=" + after.dueDate());
        }
        if (before.important() != after.important()) {
            changed.add("important");
        }
        if (before.inReport() != after.inReport()) {
            changed.add("inReport");
        }
        return changed;
    }

    private boolean replaceItems(Task task, List<Line> lines, Instant now) {
        List<TaskItem> current = items.findByTeamIdAndTaskIdAndDeletedAtIsNullOrderBySortOrder(task.teamId(),
                task.id());
        if (current.stream().map(TaskItem::line).toList().equals(lines)) {
            return false;
        }
        current.forEach(item -> item.delete(now));
        List<TaskItem> added = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            added.add(TaskItem.create(Uuids.v7(), task.teamId(), task.id(), lines.get(i), i, now));
        }
        items.saveAll(current);
        items.saveAll(added);
        items.flush();
        return true;
    }

    private Set<UUID> currentLabelIds(Task task) {
        Set<UUID> labelIds = new HashSet<>();
        labelLinks.findByTeamIdAndTaskId(task.teamId(), task.id()).forEach(link -> labelIds.add(link.labelId()));
        return labelIds;
    }

    private boolean replaceLabels(Task task, Set<UUID> labelIds, Instant now) {
        List<TaskLabelLink> current = labelLinks.findByTeamIdAndTaskId(task.teamId(), task.id());
        List<TaskLabelLink> removed = current.stream()
                .filter(link -> !labelIds.contains(link.labelId()))
                .toList();
        Set<UUID> kept = new HashSet<>();
        current.forEach(link -> kept.add(link.labelId()));
        List<TaskLabelLink> added = labelIds.stream()
                .filter(labelId -> !kept.contains(labelId))
                .map(labelId -> TaskLabelLink.create(Uuids.v7(), task.teamId(), task.id(), labelId, now))
                .toList();
        if (removed.isEmpty() && added.isEmpty()) {
            return false;
        }
        labelLinks.deleteAll(removed);
        labelLinks.flush();
        labelLinks.saveAll(added);
        labelLinks.flush();
        return true;
    }

    private boolean replaceValues(Task task, List<CustomField> fields, Map<UUID, String> contents, Instant now) {
        Map<UUID, TaskFieldValue> current = new HashMap<>();
        values.findByTeamIdAndTaskId(task.teamId(), task.id()).forEach(value -> current.put(value.fieldId(), value));
        List<TaskFieldValue> removed = new ArrayList<>();
        List<TaskFieldValue> saved = new ArrayList<>();
        for (CustomField field : fields) {
            TaskFieldValue existing = current.get(field.id());
            String content = contents.get(field.id());
            if (content == null) {
                if (existing != null) {
                    removed.add(existing);
                }
            }
            else if (existing == null) {
                saved.add(TaskFieldValue.create(Uuids.v7(), task.teamId(), task.id(), field.id(), content, now));
            }
            else if (!existing.content().equals(content)) {
                existing.change(content, now);
                saved.add(existing);
            }
        }
        if (removed.isEmpty() && saved.isEmpty()) {
            return false;
        }
        values.deleteAll(removed);
        values.flush();
        values.saveAll(saved);
        values.flush();
        return true;
    }

    private TaskView view(Task task) {
        List<ItemView> itemViews = items.findByTeamIdAndTaskIdAndDeletedAtIsNullOrderBySortOrder(task.teamId(),
                task.id()).stream()
                .map(item -> new ItemView(item.line().content(), item.line().effortMinutes(), item.line().done()))
                .toList();
        int effortMinutes = itemViews.stream().mapToInt(ItemView::effortMinutes).sum();
        Set<UUID> linked = currentLabelIds(task);
        List<UUID> labelIds = teamLabels.labels(task.teamId()).stream()
                .map(Label::id)
                .filter(linked::contains)
                .toList();
        Map<UUID, String> contents = new HashMap<>();
        values.findByTeamIdAndTaskId(task.teamId(), task.id())
                .forEach(value -> contents.put(value.fieldId(), value.content()));
        List<FieldValueView> fields = teamFields.fields(task.teamId(), TeamFields.Target.TASK).stream()
                .filter(field -> !field.hidden() && contents.containsKey(field.id()))
                .map(field -> new FieldValueView(field.id(), contents.get(field.id())))
                .toList();
        Map<UUID, AccountProfile> profiles = task.assigneeId() == null ? Map.of()
                : accounts.profiles(List.of(task.assigneeId()));
        String projectName = projects.names(task.teamId(), List.of(task.projectId())).get(task.projectId());
        return new TaskView(task.id(), task.title(), task.description(), task.projectId(), projectName,
                task.assigneeId(), displayName(profiles, task.assigneeId()), task.priority(), task.state(),
                task.startDate(), task.dueDate(), task.important(), task.inReport(), task.doneAt(), itemViews,
                effortMinutes, labelIds, fields, task.version());
    }

    private static String displayName(Map<UUID, AccountProfile> profiles, UUID accountId) {
        AccountProfile profile = accountId == null ? null : profiles.get(accountId);
        return profile == null ? null : profile.displayName();
    }

    private static ReberuException notFound() {
        return new ReberuException(ErrorCode.NOT_FOUND);
    }

    private static ReberuException forbidden() {
        return new ReberuException(ErrorCode.FORBIDDEN_ACTION);
    }

    public record Filter(TaskState state, UUID assigneeId, UUID projectId, TaskPriority priority, boolean mine,
            LocalDate dueFrom, LocalDate dueTo) {
    }

    public record TaskInput(String title, String description, UUID projectId, UUID assigneeId, TaskPriority priority,
            LocalDate startDate, LocalDate dueDate, List<ItemInput> items, List<UUID> labelIds,
            List<FieldInput> fields, Boolean important, Boolean inReport) {
    }

    public record ItemInput(String content, Integer effortMinutes, Boolean done) {
    }

    public record FieldInput(UUID fieldId, String value) {
    }

    public record TaskSummary(UUID id, String title, UUID projectId, String projectName, UUID assigneeId,
            String assigneeName, TaskPriority priority, TaskState state, LocalDate startDate, LocalDate dueDate,
            boolean important, int itemsDone, int itemsTotal, int effortMinutes, int version) {
    }

    public record TaskView(UUID id, String title, String description, UUID projectId, String projectName,
            UUID assigneeId, String assigneeName, TaskPriority priority, TaskState state, LocalDate startDate,
            LocalDate dueDate, boolean important, boolean inReport, Instant doneAt, List<ItemView> items,
            int effortMinutes, List<UUID> labelIds, List<FieldValueView> fields, int version) {
    }

    public record ItemView(String content, int effortMinutes, boolean done) {
    }

    public record FieldValueView(UUID fieldId, String value) {
    }

    private record Checked(Details details, List<Line> lines, Set<UUID> labelIds, List<CustomField> fields,
            Map<UUID, String> values) {
    }

    private record Row(String id, String title, UUID projectId, UUID assigneeId, TaskPriority priority,
            TaskState state, LocalDate startDate, LocalDate dueDate, boolean important, int itemsDone,
            int itemsTotal, int effortMinutes, int version, LocalDateTime createdAt) {
    }

    private record Position(LocalDateTime at, String id) {

        static Position of(List<String> values) {
            try {
                if (values.size() == 2) {
                    String id = values.get(1);
                    if (UUID.fromString(id).toString().equals(id)) {
                        return new Position(LocalDateTime.parse(values.get(0)), id);
                    }
                }
            }
            catch (RuntimeException invalid) {
                throw new ReberuException(ErrorCode.INVALID_REQUEST);
            }
            throw new ReberuException(ErrorCode.INVALID_REQUEST);
        }

    }

}
