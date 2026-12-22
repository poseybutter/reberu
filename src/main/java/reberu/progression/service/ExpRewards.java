package reberu.progression.service;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reberu.attendance.AttendanceRecorded;
import reberu.attendance.AttendanceStreakReached;
import reberu.core.event.DomainEventListener;
import reberu.core.module.ModuleStates;
import reberu.progression.service.ExpLedger.Grant;
import reberu.progression.service.ExpLedger.Revoke;
import reberu.task.TaskCompleted;
import reberu.task.TaskDeleted;
import reberu.task.TaskPriority;
import reberu.task.TaskReopened;
import reberu.todo.TodoChecked;
import reberu.todo.TodoUnchecked;

public class ExpRewards {

    static final String ATTENDANCE = "ATTENDANCE";
    static final String STREAK_BONUS = "STREAK_BONUS";
    static final String TASK_DONE = "TASK_DONE";
    static final String TODO_DONE = "TODO_DONE";

    static final List<String> FIXED_SOURCES = List.of(ATTENDANCE, STREAK_BONUS, TASK_DONE, TODO_DONE);

    private static final int ATTENDANCE_EXP = 10;
    private static final int ATTENDANCE_DAILY_CAP = 1;
    private static final Map<Integer, Integer> STREAK_BONUS_EXP = Map.of(3, 5, 5, 20, 20, 100);
    private static final Map<TaskPriority, Integer> TASK_EXP = Map.of(TaskPriority.LOW, 10, TaskPriority.NORMAL, 10,
            TaskPriority.HIGH, 15, TaskPriority.URGENT, 20);
    private static final int TODO_EXP = 2;
    private static final int TODO_DAILY_CAP = 10;

    private static final Logger log = LoggerFactory.getLogger(ExpRewards.class);

    private final ExpLedger ledger;

    ExpRewards(ExpLedger ledger) {
        this.ledger = ledger;
    }

    @DomainEventListener
    void on(AttendanceRecorded event) {
        ledger.grant(new Grant(event.orgId(), event.teamId(), event.accountId(), ATTENDANCE,
                key(ATTENDANCE, event.teamId(), event.accountId(), event.workday()), ATTENDANCE_EXP,
                ATTENDANCE_DAILY_CAP, event.workday(), null));
    }

    @DomainEventListener
    void on(AttendanceStreakReached event) {
        Integer amount = STREAK_BONUS_EXP.get(event.threshold());
        if (amount == null) {
            log.warn("연속 출석 보너스 양 없음: 문턱 {}", event.threshold());
            return;
        }
        ledger.grant(new Grant(event.orgId(), event.teamId(), event.accountId(), STREAK_BONUS,
                key(STREAK_BONUS, event.teamId(), event.accountId(), event.streakStart(), event.threshold()), amount,
                null, event.workday(), null));
    }

    @DomainEventListener
    void on(TaskCompleted event) {
        ledger.grant(new Grant(event.orgId(), event.teamId(), event.assigneeId(), TASK_DONE,
                key(TASK_DONE, event.teamId(), event.taskId()), TASK_EXP.get(event.priority()), null, null,
                event.version()));
    }

    @DomainEventListener
    void on(TaskReopened event) {
        ledger.revoke(new Revoke(event.orgId(), event.teamId(), TASK_DONE, key(TASK_DONE, event.teamId(),
                event.taskId()), event.version()));
    }

    @DomainEventListener
    void on(TaskDeleted event) {
        ledger.revoke(new Revoke(event.orgId(), event.teamId(), TASK_DONE, key(TASK_DONE, event.teamId(),
                event.taskId()), event.version()));
    }

    @DomainEventListener
    void on(TodoChecked event) {
        ledger.grant(new Grant(event.orgId(), event.teamId(), event.accountId(), TODO_DONE,
                key(TODO_DONE, event.teamId(), event.todoId()), TODO_EXP, TODO_DAILY_CAP, event.doneOn(),
                event.version()));
    }

    @DomainEventListener
    void on(TodoUnchecked event) {
        ledger.revoke(new Revoke(event.orgId(), event.teamId(), TODO_DONE, key(TODO_DONE, event.teamId(),
                event.todoId()), event.version()));
    }

    static void requireUnclaimedFixedSources(ModuleStates moduleStates) {
        List<String> claimed = FIXED_SOURCES.stream()
                .flatMap(source -> moduleStates.expSourceOwner(source).map(module -> source + " ← " + module).stream())
                .toList();
        if (!claimed.isEmpty()) {
            throw new IllegalStateException("모듈 등록 오류(ARCH-MOD-01):\n"
                    + claimed.stream().map(entry -> "고정 기능 EXP 출처를 모듈이 등록함(V6): " + entry)
                            .collect(Collectors.joining("\n")));
        }
    }

    static String key(String source, UUID teamId, Object... parts) {
        StringBuilder key = new StringBuilder(source).append(':').append(teamId);
        for (Object part : parts) {
            key.append(':').append(part);
        }
        return key.toString();
    }

}
