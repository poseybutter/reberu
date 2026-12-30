package reberu.project.service;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import reberu.core.access.AccessLevel;
import reberu.core.access.AccessRecheck;
import reberu.core.access.MembershipDirectory;
import reberu.core.access.MembershipDirectory.Role;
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
import reberu.core.support.SupportedDates;
import reberu.core.support.Uuids;
import reberu.core.tenancy.TeamFields;
import reberu.core.tenancy.TeamFields.CustomField;
import reberu.core.tenancy.TeamFields.Kind;
import reberu.core.tenancy.TeamLocks;
import reberu.project.ProjectTaskCounts;
import reberu.project.Projects.State;
import reberu.project.entity.Project;
import reberu.project.entity.Project.Details;
import reberu.project.entity.ProjectFieldValue;
import reberu.project.entity.ProjectMember;
import reberu.project.repository.ProjectFieldValueRepository;
import reberu.project.repository.ProjectMemberRepository;
import reberu.project.repository.ProjectRepository;

public class ProjectService {

    public static final int QUERY_MAX = 40;
    public static final int DEFAULT_LIMIT = 20;
    public static final int MAX_LIMIT = 100;

    static final String CREATED = "PROJECT_CREATED";
    static final String CHANGED = "PROJECT_CHANGED";
    static final String ARCHIVED = "PROJECT_ARCHIVED";
    static final String RESTORED = "PROJECT_RESTORED";

    private static final String TARGET = "PROJECT";
    private static final Pattern INVISIBLE = Pattern.compile("[\\p{Cc}\\p{Cf}\\p{Cs}\\p{Co}\\p{Cn}\\p{Zl}\\p{Zp}]");

    private final ProjectRepository projects;
    private final ProjectMemberRepository members;
    private final ProjectFieldValueRepository values;
    private final TeamLocks teamLocks;
    private final AccessRecheck recheck;
    private final TeamFields teamFields;
    private final MembershipDirectory directory;
    private final Accounts accounts;
    private final ActivityLogs activityLogs;
    private final CursorCodec cursors;
    private final JdbcClient jdbc;
    private final ProjectTaskCounts taskCounts;
    private final ProjectProperties properties;
    private final Clock clock;

    ProjectService(ProjectRepository projects, ProjectMemberRepository members, ProjectFieldValueRepository values,
            TeamLocks teamLocks, AccessRecheck recheck, TeamFields teamFields, MembershipDirectory directory,
            Accounts accounts, ActivityLogs activityLogs, CursorCodec cursors, JdbcClient jdbc,
            ProjectTaskCounts taskCounts, ProjectProperties properties, Clock clock) {
        this.projects = projects;
        this.members = members;
        this.values = values;
        this.teamLocks = teamLocks;
        this.recheck = recheck;
        this.teamFields = teamFields;
        this.directory = directory;
        this.accounts = accounts;
        this.activityLogs = activityLogs;
        this.cursors = cursors;
        this.jdbc = jdbc;
        this.taskCounts = taskCounts;
        this.properties = properties;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public CursorPage<ProjectSummary> list(UUID teamId, UUID accountId, State state, String query, boolean mine,
            String cursor, int limit) {
        State listed = state == null ? State.ACTIVE : state;
        String term = query == null ? "" : query.strip();
        if (term.codePointCount(0, term.length()) > QUERY_MAX) {
            throw invalid("q", FieldReason.TOO_LONG);
        }
        String scope = "projects:" + teamId + ":" + listed + ":" + mine;
        Position after = cursor == null ? null : Position.of(cursors.decode(scope, cursor));
        StringBuilder sql = new StringBuilder("""
                SELECT p.id, p.name, p.lead_id, p.state, p.version, p.created_at,
                       (SELECT COUNT(*) FROM project_member pm
                        WHERE pm.team_id = p.team_id AND pm.project_id = p.id) AS member_count
                FROM project p
                WHERE p.team_id = :team AND p.state = :state
                """);
        if (!term.isEmpty()) {
            sql.append(" AND LOWER(p.name) LIKE :pattern ESCAPE '!'");
        }
        if (mine) {
            sql.append(" AND EXISTS (SELECT 1 FROM project_member me WHERE me.team_id = p.team_id")
                    .append(" AND me.project_id = p.id AND me.account_id = :account)");
        }
        if (after != null) {
            sql.append(" AND (p.created_at < :afterAt OR (p.created_at = :afterAt AND p.id < :afterId))");
        }
        sql.append(" ORDER BY p.created_at DESC, p.id DESC LIMIT :limit");
        JdbcClient.StatementSpec statement = jdbc.sql(sql.toString())
                .param("team", teamId.toString())
                .param("state", listed.name())
                .param("limit", limit + 1);
        if (!term.isEmpty()) {
            statement = statement.param("pattern", "%" + escapeLike(term.toLowerCase(Locale.ROOT)) + "%");
        }
        if (mine) {
            statement = statement.param("account", accountId.toString());
        }
        if (after != null) {
            statement = statement.param("afterAt", after.at()).param("afterId", after.id());
        }
        List<Row> rows = statement.query((rs, rowNum) -> {
            String lead = rs.getString("lead_id");
            return new Row(rs.getString("id"), rs.getString("name"), lead == null ? null : UUID.fromString(lead),
                    State.valueOf(rs.getString("state")), rs.getInt("version"), rs.getInt("member_count"),
                    rs.getObject("created_at", LocalDateTime.class));
        }).list();
        List<Row> page = rows.size() > limit ? rows.subList(0, limit) : rows;
        Map<UUID, AccountProfile> profiles = accounts.profiles(page.stream().map(Row::leadId)
                .filter(Objects::nonNull).toList());
        Map<UUID, Integer> counts = taskCounts.counts(teamId, page.stream().map(row -> UUID.fromString(row.id()))
                .toList());
        List<ProjectSummary> items = page.stream().map(row -> new ProjectSummary(UUID.fromString(row.id()),
                row.name(), row.leadId(), displayName(profiles, row.leadId()), row.memberCount(),
                counts.getOrDefault(UUID.fromString(row.id()), 0), row.state(), row.version())).toList();
        if (rows.size() <= limit) {
            return new CursorPage<>(items, null);
        }
        Row last = page.get(limit - 1);
        return new CursorPage<>(items, cursors.encode(scope, List.of(last.createdAt().toString(), last.id())));
    }

    @Transactional(readOnly = true)
    public ProjectView get(UUID teamId, UUID projectId) {
        Project project = projects.findByTeamIdAndId(teamId, projectId).orElseThrow(ProjectService::notFound);
        return view(project);
    }

    @Transactional
    public UUID create(UUID orgId, UUID teamId, UUID actorId, ProjectInput input) {
        teamLocks.lockActive(orgId, teamId);
        recheck.team(orgId, teamId, actorId, AccessLevel.TEAM_ADMIN);
        Checked checked = check(teamId, input);
        Instant now = clock.instant();
        Project project = Project.create(Uuids.v7(), teamId, checked.details(), now);
        projects.saveAndFlush(project);
        replaceMembers(project, checked.memberIds(), now);
        replaceValues(project, checked.fields(), checked.values(), now);
        activityLogs.recordTeam(teamId, new ActivityEntry(actorId, CREATED, TARGET, project.id(), null, null));
        return project.id();
    }

    @Transactional
    public ProjectView update(UUID orgId, UUID teamId, UUID projectId, UUID actorId, Integer version,
            ProjectInput input) {
        teamLocks.lockActive(orgId, teamId);
        recheck.team(orgId, teamId, actorId, AccessLevel.TEAM_ADMIN);
        Project project = projects.findForUpdate(teamId, projectId).orElseThrow(ProjectService::notFound);
        if (project.state() != State.ACTIVE) {
            throw new ReberuException(ErrorCode.READ_ONLY);
        }
        if (version == null || version != project.version()) {
            throw new ReberuException(ErrorCode.VERSION_CONFLICT);
        }
        Checked checked = check(teamId, input);
        Instant now = clock.instant();
        List<String> changed = changes(project.details(), checked.details());
        if (replaceMembers(project, checked.memberIds(), now)) {
            changed.add("members");
        }
        if (replaceValues(project, checked.fields(), checked.values(), now)) {
            changed.add("fields");
        }
        if (!changed.isEmpty()) {
            project.change(checked.details(), now);
            projects.saveAndFlush(project);
            activityLogs.recordTeam(teamId, new ActivityEntry(actorId, CHANGED, TARGET, projectId, null,
                    String.join(";", changed)));
        }
        return view(project);
    }

    @Transactional
    public void archive(UUID orgId, UUID teamId, UUID projectId, UUID actorId) {
        teamLocks.lockActive(orgId, teamId);
        recheck.team(orgId, teamId, actorId, AccessLevel.TEAM_ADMIN);
        Project project = projects.findForUpdate(teamId, projectId).orElseThrow(ProjectService::notFound);
        if (project.state() == State.ARCHIVED) {
            throw new ReberuException(ErrorCode.ALREADY_PROCESSED);
        }
        project.archive(clock.instant());
        projects.saveAndFlush(project);
        activityLogs.recordTeam(teamId, new ActivityEntry(actorId, ARCHIVED, TARGET, projectId, null, null));
    }

    @Transactional
    public void restore(UUID orgId, UUID teamId, UUID projectId, UUID actorId) {
        teamLocks.lockActive(orgId, teamId);
        recheck.team(orgId, teamId, actorId, AccessLevel.TEAM_ADMIN);
        Project project = projects.findForUpdate(teamId, projectId).orElseThrow(ProjectService::notFound);
        if (project.state() == State.ACTIVE) {
            throw new ReberuException(ErrorCode.ALREADY_PROCESSED);
        }
        project.restore(clock.instant());
        projects.saveAndFlush(project);
        activityLogs.recordTeam(teamId, new ActivityEntry(actorId, RESTORED, TARGET, projectId, null, null));
    }

    private Checked check(UUID teamId, ProjectInput input) {
        Set<UUID> memberIds = new LinkedHashSet<>();
        if (input.leadId() != null) {
            memberIds.add(input.leadId());
        }
        if (input.memberIds() != null) {
            for (UUID memberId : input.memberIds()) {
                if (memberId == null) {
                    throw invalid("memberIds", FieldReason.NOT_ALLOWED_VALUE);
                }
                memberIds.add(memberId);
            }
        }
        if (memberIds.size() > properties.maxMembers()) {
            throw invalid("memberIds", FieldReason.TOO_LONG);
        }
        Map<UUID, Role> active = directory.activeTeamMembers(teamId, memberIds);
        if (!active.keySet().containsAll(memberIds)) {
            throw notFound();
        }
        List<FieldViolation> violations = new ArrayList<>();
        String name = checkName(violations, input.name());
        String description = checkText(violations, "description", input.description(), Project.DESCRIPTION_MAX,
                true);
        if (input.leadId() != null && active.get(input.leadId()) == Role.VIEWER) {
            violations.add(new FieldViolation("leadId", FieldReason.NOT_ALLOWED_VALUE));
        }
        boolean startSupported = input.startDate() == null || SupportedDates.supports(input.startDate());
        boolean endSupported = input.endDate() == null || SupportedDates.supports(input.endDate());
        if (!startSupported) {
            violations.add(new FieldViolation("startDate", FieldReason.NOT_ALLOWED_VALUE));
        }
        if (!endSupported) {
            violations.add(new FieldViolation("endDate", FieldReason.NOT_ALLOWED_VALUE));
        }
        if (startSupported && endSupported && input.startDate() != null && input.endDate() != null
                && input.startDate().isAfter(input.endDate())) {
            violations.add(new FieldViolation("endDate", FieldReason.NOT_ALLOWED_VALUE));
        }
        List<CustomField> fields = teamFields.fields(teamId, TeamFields.Target.PROJECT).stream()
                .filter(field -> !field.hidden())
                .toList();
        Map<UUID, String> fieldValues = checkFields(violations, fields, input.fields());
        if (!violations.isEmpty()) {
            throw new ReberuException(ErrorCode.INVALID_REQUEST, violations);
        }
        return new Checked(new Details(name, description, input.leadId(), input.startDate(), input.endDate()),
                memberIds, fields, fieldValues);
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
            FieldReason reason = textReason(value, ProjectFieldValue.CONTENT_MAX, field.kind() == Kind.MEMO);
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

    private static String checkName(List<FieldViolation> violations, String name) {
        if (name == null || name.isBlank()) {
            violations.add(new FieldViolation("name", FieldReason.REQUIRED));
            return null;
        }
        String stripped = name.strip();
        FieldReason reason = textReason(stripped, Project.NAME_MAX, false);
        if (reason != null) {
            violations.add(new FieldViolation("name", reason));
        }
        return stripped;
    }

    private static String checkText(List<FieldViolation> violations, String field, String text, int max,
            boolean multiline) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String stripped = (multiline ? unifyLineBreaks(text) : text).strip();
        FieldReason reason = textReason(stripped, max, multiline);
        if (reason != null) {
            violations.add(new FieldViolation(field, reason));
        }
        return stripped;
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
        if (!before.name().equals(after.name())) {
            changed.add("name");
        }
        if (!Objects.equals(before.description(), after.description())) {
            changed.add("description");
        }
        if (!Objects.equals(before.leadId(), after.leadId())) {
            changed.add("leadId");
        }
        if (!Objects.equals(before.startDate(), after.startDate())) {
            changed.add("startDate=" + dateValue(after.startDate()));
        }
        if (!Objects.equals(before.endDate(), after.endDate())) {
            changed.add("endDate=" + dateValue(after.endDate()));
        }
        return changed;
    }

    private boolean replaceMembers(Project project, Set<UUID> memberIds, Instant now) {
        List<ProjectMember> current = members.findByTeamIdAndProjectId(project.teamId(), project.id());
        List<ProjectMember> removed = current.stream()
                .filter(member -> !memberIds.contains(member.accountId()))
                .toList();
        Set<UUID> kept = new HashSet<>();
        current.forEach(member -> kept.add(member.accountId()));
        List<ProjectMember> added = memberIds.stream()
                .filter(accountId -> !kept.contains(accountId))
                .map(accountId -> ProjectMember.create(Uuids.v7(), project.teamId(), project.id(), accountId, now))
                .toList();
        if (removed.isEmpty() && added.isEmpty()) {
            return false;
        }
        members.deleteAll(removed);
        members.flush();
        members.saveAll(added);
        members.flush();
        return true;
    }

    private boolean replaceValues(Project project, List<CustomField> fields, Map<UUID, String> contents,
            Instant now) {
        Map<UUID, ProjectFieldValue> current = new HashMap<>();
        values.findByTeamIdAndProjectId(project.teamId(), project.id())
                .forEach(value -> current.put(value.fieldId(), value));
        List<ProjectFieldValue> removed = new ArrayList<>();
        List<ProjectFieldValue> saved = new ArrayList<>();
        for (CustomField field : fields) {
            ProjectFieldValue existing = current.get(field.id());
            String content = contents.get(field.id());
            if (content == null) {
                if (existing != null) {
                    removed.add(existing);
                }
            }
            else if (existing == null) {
                saved.add(ProjectFieldValue.create(Uuids.v7(), project.teamId(), project.id(), field.id(), content,
                        now));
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

    private ProjectView view(Project project) {
        List<UUID> memberIds = members.findByTeamIdAndProjectId(project.teamId(), project.id()).stream()
                .map(ProjectMember::accountId)
                .toList();
        Set<UUID> accountIds = new HashSet<>(memberIds);
        if (project.leadId() != null) {
            accountIds.add(project.leadId());
        }
        Map<UUID, AccountProfile> profiles = accounts.profiles(accountIds);
        Map<UUID, String> contents = new HashMap<>();
        values.findByTeamIdAndProjectId(project.teamId(), project.id())
                .forEach(value -> contents.put(value.fieldId(), value.content()));
        List<FieldValueView> fields = teamFields.fields(project.teamId(), TeamFields.Target.PROJECT).stream()
                .filter(field -> !field.hidden() && contents.containsKey(field.id()))
                .map(field -> new FieldValueView(field.id(), contents.get(field.id())))
                .toList();
        List<MemberView> memberViews = memberIds.stream()
                .map(id -> new MemberView(id, displayName(profiles, id)))
                .sorted(Comparator.comparing(MemberView::displayName, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(view -> view.accountId().toString()))
                .toList();
        return new ProjectView(project.id(), project.name(), project.description(), project.leadId(),
                displayName(profiles, project.leadId()), memberViews, project.startDate(), project.endDate(), fields,
                project.state(), project.version());
    }

    private static String displayName(Map<UUID, AccountProfile> profiles, UUID accountId) {
        AccountProfile profile = accountId == null ? null : profiles.get(accountId);
        return profile == null ? null : profile.displayName();
    }

    private static String dateValue(LocalDate date) {
        return date == null ? "" : date.toString();
    }

    private static String escapeLike(String value) {
        return value.replace("!", "!!").replace("%", "!%").replace("_", "!_");
    }

    private static ReberuException invalid(String field, FieldReason reason) {
        return new ReberuException(ErrorCode.INVALID_REQUEST, List.of(new FieldViolation(field, reason)));
    }

    private static ReberuException notFound() {
        return new ReberuException(ErrorCode.NOT_FOUND);
    }

    public record ProjectInput(String name, String description, UUID leadId, List<UUID> memberIds,
            LocalDate startDate, LocalDate endDate, List<FieldInput> fields) {
    }

    public record FieldInput(UUID fieldId, String value) {
    }

    public record ProjectSummary(UUID id, String name, UUID leadId, String leadName, int memberCount, int taskCount,
            State state, int version) {
    }

    public record ProjectView(UUID id, String name, String description, UUID leadId, String leadName,
            List<MemberView> members, LocalDate startDate, LocalDate endDate, List<FieldValueView> fields,
            State state, int version) {
    }

    public record MemberView(UUID accountId, String displayName) {
    }

    public record FieldValueView(UUID fieldId, String value) {
    }

    private record Checked(Details details, Set<UUID> memberIds, List<CustomField> fields,
            Map<UUID, String> values) {
    }

    private record Row(String id, String name, UUID leadId, State state, int version, int memberCount,
            LocalDateTime createdAt) {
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
