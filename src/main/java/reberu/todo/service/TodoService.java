package reberu.todo.service;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import reberu.core.access.AccessLevel;
import reberu.core.access.AccessRecheck;
import reberu.core.access.TeamContext;
import reberu.core.calendar.Workdays;
import reberu.core.support.CursorCodec;
import reberu.core.support.CursorPage;
import reberu.core.support.ErrorCode;
import reberu.core.support.FieldReason;
import reberu.core.support.FieldViolation;
import reberu.core.support.ReberuException;
import reberu.core.support.SupportedDates;
import reberu.core.support.Uuids;
import reberu.core.tenancy.TeamLocks;
import reberu.todo.TodoChecked;
import reberu.todo.TodoUnchecked;
import reberu.todo.entity.Todo;
import reberu.todo.repository.TodoRepository;

public class TodoService {

    public static final int DAY_MAX = 50;
    public static final int FUTURE_DAYS = 30;
    public static final int DEFAULT_LIMIT = 20;
    public static final int MAX_LIMIT = 100;

    private static final Pattern INVISIBLE = Pattern.compile("[\\p{Cc}\\p{Cf}\\p{Cs}\\p{Co}\\p{Cn}\\p{Zl}\\p{Zp}]");

    private final TodoRepository todos;
    private final TeamLocks teamLocks;
    private final AccessRecheck recheck;
    private final Workdays workdays;
    private final ApplicationEventPublisher events;
    private final CursorCodec cursors;
    private final JdbcClient jdbc;
    private final Clock clock;

    TodoService(TodoRepository todos, TeamLocks teamLocks, AccessRecheck recheck, Workdays workdays,
            ApplicationEventPublisher events, CursorCodec cursors, JdbcClient jdbc, Clock clock) {
        this.todos = todos;
        this.teamLocks = teamLocks;
        this.recheck = recheck;
        this.workdays = workdays;
        this.events = events;
        this.cursors = cursors;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public DayView day(TeamContext team, LocalDate day) {
        requireSupported(day);
        LocalDate target = day == null ? workdays.today(team.orgId()) : day;
        return dayView(target, todos.findDay(team.teamId(), team.accountId(), target));
    }

    @Transactional(readOnly = true)
    public CursorPage<TodoView> overdue(TeamContext team, String cursor, int limit) {
        String scope = "todos-overdue:" + team.teamId() + ":" + team.accountId();
        Position after = cursor == null ? null : Position.of(cursors.decode(scope, cursor));
        StringBuilder sql = new StringBuilder("""
                SELECT id, day, content, done, done_on, sort_order, version FROM todo
                WHERE team_id = :team AND account_id = :account AND deleted_at IS NULL AND done = :done
                  AND day < :today
                """);
        if (after != null) {
            sql.append("""
                     AND (day < :afterDay OR (day = :afterDay AND (sort_order > :afterOrder
                          OR (sort_order = :afterOrder AND id > :afterId))))
                    """);
        }
        sql.append(" ORDER BY day DESC, sort_order, id LIMIT :limit");
        JdbcClient.StatementSpec statement = jdbc.sql(sql.toString())
                .param("team", team.teamId().toString())
                .param("account", team.accountId().toString())
                .param("done", false)
                .param("today", workdays.today(team.orgId()))
                .param("limit", limit + 1);
        if (after != null) {
            statement = statement.param("afterDay", after.day()).param("afterOrder", after.order())
                    .param("afterId", after.id());
        }
        List<TodoView> rows = statement.query((rs, rowNum) -> new TodoView(UUID.fromString(rs.getString("id")),
                rs.getObject("day", LocalDate.class), rs.getString("content"), rs.getBoolean("done"),
                rs.getObject("done_on", LocalDate.class), rs.getInt("sort_order"), rs.getInt("version"))).list();
        if (rows.size() <= limit) {
            return new CursorPage<>(rows, null);
        }
        List<TodoView> page = rows.subList(0, limit);
        TodoView last = page.get(limit - 1);
        return new CursorPage<>(page, cursors.encode(scope, List.of(last.day().toString(),
                Integer.toString(last.sortOrder()), last.id().toString())));
    }

    @Transactional
    public UUID create(TeamContext requested, LocalDate day, String content) {
        TeamContext team = lock(requested);
        LocalDate today = workdays.today(team.orgId());
        LocalDate target = day == null ? today : day;
        String checked = checkContent(content);
        if (target.isBefore(today) || target.isAfter(today.plusDays(FUTURE_DAYS))) {
            throw new ReberuException(ErrorCode.INVALID_REQUEST,
                    List.of(new FieldViolation("day", FieldReason.NOT_ALLOWED_VALUE)));
        }
        requireRoom(team, target);
        Todo todo = Todo.create(Uuids.v7(), team.teamId(), team.accountId(), target, checked,
                todos.lastOrder(team.teamId(), team.accountId(), target) + 1, clock.instant());
        todos.saveAndFlush(todo);
        return todo.id();
    }

    @Transactional
    public TodoView update(TeamContext requested, UUID todoId, Integer version, String content) {
        TeamContext team = lock(requested);
        Todo todo = own(team, todoId);
        if (version == null || version != todo.version()) {
            throw new ReberuException(ErrorCode.VERSION_CONFLICT);
        }
        if (todo.rename(checkContent(content), clock.instant())) {
            todos.saveAndFlush(todo);
        }
        return view(todo);
    }

    @Transactional
    public TodoView setDone(TeamContext requested, UUID todoId, boolean done) {
        TeamContext team = lock(requested);
        Todo todo = own(team, todoId);
        if (todo.done() == done) {
            throw new ReberuException(ErrorCode.ALREADY_PROCESSED);
        }
        Instant now = clock.instant();
        if (done) {
            todo.check(workdays.today(team.orgId()), now);
            todos.saveAndFlush(todo);
            events.publishEvent(new TodoChecked(team.orgId(), team.teamId(), todoId, team.accountId(),
                    todo.doneOn(), todo.version()));
        }
        else {
            LocalDate doneOn = todo.doneOn();
            todo.uncheck(now);
            todos.saveAndFlush(todo);
            events.publishEvent(new TodoUnchecked(team.orgId(), team.teamId(), todoId, team.accountId(), doneOn,
                    todo.version()));
        }
        return view(todo);
    }

    @Transactional
    public DayView reorder(TeamContext requested, LocalDate day, List<UUID> todoIds) {
        TeamContext team = lock(requested);
        requireSupported(day);
        List<Todo> current = todos.findDayForUpdate(team.teamId(), team.accountId(), day);
        Map<UUID, Todo> byId = current.stream().collect(Collectors.toMap(Todo::id, Function.identity()));
        if (todoIds == null || todoIds.stream().anyMatch(Objects::isNull) || todoIds.size() != current.size()
                || new HashSet<>(todoIds).size() != todoIds.size() || !byId.keySet().equals(Set.copyOf(todoIds))) {
            throw new ReberuException(ErrorCode.INVALID_REQUEST,
                    List.of(new FieldViolation("todoIds", FieldReason.NOT_ALLOWED_VALUE)));
        }
        Instant now = clock.instant();
        for (int order = 0; order < todoIds.size(); order++) {
            Todo todo = byId.get(todoIds.get(order));
            todo.reorder(order, now);
            todos.saveAndFlush(todo);
        }
        return dayView(day, todoIds.stream().map(byId::get).toList());
    }

    @Transactional
    public TodoView moveToToday(TeamContext requested, UUID todoId) {
        TeamContext team = lock(requested);
        Todo todo = own(team, todoId);
        LocalDate today = workdays.today(team.orgId());
        if (todo.done() || !todo.day().isBefore(today)) {
            throw new ReberuException(ErrorCode.ALREADY_PROCESSED);
        }
        requireRoom(team, today);
        todo.moveTo(today, todos.lastOrder(team.teamId(), team.accountId(), today) + 1, clock.instant());
        todos.saveAndFlush(todo);
        return view(todo);
    }

    @Transactional
    public void delete(TeamContext requested, UUID todoId) {
        TeamContext team = lock(requested);
        Todo todo = own(team, todoId);
        boolean wasDone = todo.done();
        LocalDate doneOn = todo.doneOn();
        todo.delete(clock.instant());
        todos.saveAndFlush(todo);
        if (wasDone) {
            events.publishEvent(new TodoUnchecked(team.orgId(), team.teamId(), todoId, team.accountId(), doneOn,
                    todo.version()));
        }
    }

    private TeamContext lock(TeamContext requested) {
        teamLocks.lockActive(requested.orgId(), requested.teamId());
        return recheck.team(requested.orgId(), requested.teamId(), requested.accountId(),
                AccessLevel.TEAM_MEMBERSHIP);
    }

    private Todo own(TeamContext team, UUID todoId) {
        return todos.findForUpdate(team.teamId(), team.accountId(), todoId)
                .orElseThrow(() -> new ReberuException(ErrorCode.NOT_FOUND));
    }

    private void requireRoom(TeamContext team, LocalDate day) {
        if (todos.countDay(team.teamId(), team.accountId(), day) >= DAY_MAX) {
            throw new ReberuException(ErrorCode.LIMIT_EXCEEDED);
        }
    }

    private static void requireSupported(LocalDate day) {
        if (day != null && !SupportedDates.supports(day)) {
            throw new ReberuException(ErrorCode.INVALID_REQUEST,
                    List.of(new FieldViolation("day", FieldReason.NOT_ALLOWED_VALUE)));
        }
    }

    private static String checkContent(String content) {
        if (content == null || content.isBlank()) {
            throw invalidContent(FieldReason.REQUIRED);
        }
        String stripped = content.strip();
        if (stripped.codePointCount(0, stripped.length()) > Todo.CONTENT_MAX) {
            throw invalidContent(FieldReason.TOO_LONG);
        }
        if (INVISIBLE.matcher(stripped).find()) {
            throw invalidContent(FieldReason.INVALID_FORMAT);
        }
        return stripped;
    }

    private static ReberuException invalidContent(FieldReason reason) {
        return new ReberuException(ErrorCode.INVALID_REQUEST, List.of(new FieldViolation("content", reason)));
    }

    private static DayView dayView(LocalDate day, List<Todo> items) {
        return new DayView(day, items.stream().map(TodoService::view).toList());
    }

    private static TodoView view(Todo todo) {
        return new TodoView(todo.id(), todo.day(), todo.content(), todo.done(), todo.doneOn(), todo.sortOrder(),
                todo.version());
    }

    public record DayView(LocalDate day, List<TodoView> items) {
    }

    public record TodoView(UUID id, LocalDate day, String content, boolean done, LocalDate doneOn, int sortOrder,
            int version) {
    }

    private record Position(LocalDate day, int order, String id) {

        static Position of(List<String> values) {
            try {
                if (values.size() == 3) {
                    String id = values.get(2);
                    if (UUID.fromString(id).toString().equals(id)) {
                        return new Position(LocalDate.parse(values.get(0)), Integer.parseInt(values.get(1)), id);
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
