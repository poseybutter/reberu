package reberu.progression.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static reberu.TestCsrf.csrfToken;

import fakemodule.exp.FakeExpModule;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import reberu.TestcontainersConfiguration;
import reberu.attendance.AttendanceRecorded;
import reberu.attendance.AttendanceStreakReached;
import reberu.core.account.Accounts;
import reberu.core.account.GoogleProfile;
import reberu.core.auth.security.AccountAuthentication;
import reberu.progression.LevelUp;
import reberu.progression.service.ExpLedger.Grant;
import reberu.progression.service.ExpLedger.Revoke;
import reberu.task.TaskCompleted;
import reberu.task.TaskDeleted;
import reberu.task.TaskPriority;
import reberu.task.TaskReopened;
import reberu.todo.TodoChecked;
import reberu.todo.TodoUnchecked;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, ExpLedgerTest.ExpModule.class})
@RecordApplicationEvents
class ExpLedgerTest {

    private static final List<String> TABLES = List.of("exp_ledger", "member_progress", "level_reward_unlock",
            "exp_key_state", "team_module_state", "org_activity_log", "team_activity_log", "team_membership", "team",
            "job_type", "org_membership", "organization", "api_idempotency_key", "account_consent", "account");

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    private static final Duration WAIT = Duration.ofSeconds(10);

    @TestConfiguration(proxyBeanMethods = false)
    static class ExpModule {

        @Bean
        FakeExpModule fakeExpModule() {
            return new FakeExpModule();
        }

    }

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    Accounts accounts;

    @Autowired
    JsonMapper jsonMapper;

    @Autowired
    ApplicationEvents events;

    @Autowired
    ApplicationEventPublisher publisher;

    @Autowired
    PlatformTransactionManager transactionManager;

    @Autowired
    ExpLedger ledger;

    private ExpRewards rewards;
    private UUID orgAdmin;
    private UUID member;
    private UUID other;
    private UUID org;
    private UUID team;

    @BeforeEach
    void setUp() throws Exception {
        for (String table : TABLES) {
            jdbc.sql("DELETE FROM " + table).update();
        }
        rewards = new ExpRewards(ledger);
        orgAdmin = newAccount("orgadmin");
        member = newAccount("member");
        other = newAccount("other");
        org = UUID.fromString(json(createOrg(), 201).get("orgId").asString());
        team = UUID.fromString(createTeam());
    }

    @Test
    @DisplayName("RULE-TEST-02: 업무 완료 이벤트로 담당자에게 지급, 되돌리기·지우기 이벤트로 회수, 담당자 없는 완료는 지급 없음")
    void grantsAndRevokesTaskThroughEvents() {
        UUID task = UUID.randomUUID();
        String key = ExpRewards.key(ExpRewards.TASK_DONE, team, task);

        publish(new TaskCompleted(org, team, task, member, TaskPriority.URGENT, 2));
        await().atMost(WAIT).untilAsserted(() -> assertThat(amounts(key)).containsExactly(20));
        publish(new TaskReopened(org, team, task, 3));
        await().atMost(WAIT).untilAsserted(() -> assertThat(amounts(key)).containsExactly(20, -20));
        publish(new TaskCompleted(org, team, task, null, TaskPriority.HIGH, 4));
        await().atMost(WAIT).untilAsserted(() -> assertThat(keyVersion(key)).isEqualTo(4));
        assertThat(amounts(key)).containsExactly(20, -20);
        publish(new TaskCompleted(org, team, task, other, TaskPriority.HIGH, 6));
        await().atMost(WAIT).untilAsserted(() -> assertThat(amounts(key)).containsExactly(20, -20, 15));
        publish(new TaskDeleted(org, team, task, 7));
        await().atMost(WAIT).untilAsserted(() -> assertThat(amounts(key)).containsExactly(20, -20, 15, -15));

        assertThat(accountsOf(key)).containsExactly(member, member, other, other);
        assertThat(progress(member).totalExp()).isZero();
        assertThat(progress(other).totalExp()).isZero();
    }

    @Test
    @DisplayName("출석 이벤트로 근무일마다 한 번 지급, 연속 출석 문턱은 정한 양, 정하지 않은 문턱은 지급 없음")
    void grantsAttendanceThroughEvents() {
        LocalDate workday = today();
        String attendance = ExpRewards.key(ExpRewards.ATTENDANCE, team, member, workday);
        String bonus = ExpRewards.key(ExpRewards.STREAK_BONUS, team, member, workday.minusDays(2), 3);

        AttendanceRecorded recorded = new AttendanceRecorded(org, team, member, workday, Instant.now(), 3,
                workday.minusDays(2));
        publish(recorded);
        publish(recorded);
        publish(new AttendanceStreakReached(org, team, member, workday.minusDays(2), 3, workday));
        publish(new AttendanceStreakReached(org, team, member, workday.minusDays(2), 4, workday));
        await().atMost(WAIT).untilAsserted(() -> {
            assertThat(amounts(attendance)).containsExactly(10);
            assertThat(amounts(bonus)).containsExactly(5);
        });
        await().during(Duration.ofMillis(500)).atMost(WAIT).untilAsserted(() ->
                assertThat(progress(member).totalExp()).isEqualTo(15));
        assertThat(jdbc.sql("SELECT COUNT(*) FROM exp_ledger").query(Integer.class).single()).isEqualTo(2);
    }

    @Test
    @DisplayName("RULE-TEST-03·RULE-EXP-01~03: 완료·해제·완료를 되풀이해도 키 합은 0 또는 한 몫, 같은 이벤트 두 번은 한 번, 회수 양은 마지막 지급 양")
    void keepsOneShareAcrossTransitions() {
        UUID task = UUID.randomUUID();
        String key = ExpRewards.key(ExpRewards.TASK_DONE, team, task);

        TaskCompleted urgent = new TaskCompleted(org, team, task, member, TaskPriority.URGENT, 2);
        rewards.on(urgent);
        rewards.on(urgent);
        assertThat(amounts(key)).containsExactly(20);
        rewards.on(new TaskReopened(org, team, task, 3));
        rewards.on(new TaskReopened(org, team, task, 3));
        assertThat(amounts(key)).containsExactly(20, -20);
        rewards.on(new TaskCompleted(org, team, task, member, TaskPriority.LOW, 4));
        rewards.on(new TaskReopened(org, team, task, 6));
        rewards.on(new TaskCompleted(org, team, task, member, TaskPriority.URGENT, 7));
        rewards.on(new TaskDeleted(org, team, task, 9));

        assertThat(amounts(key)).containsExactly(20, -20, 10, -10, 20, -20);
        assertThat(seqs(key)).containsExactly(1, 2, 3, 4, 5, 6);
        assertThat(progress(member).totalExp()).isZero();
    }

    @Test
    @DisplayName("RULE-EXP-07: 늦게 온 옛 판 이벤트는 무시: 되돌리기 뒤에 도착한 완료, 체크 풀기 뒤에 도착한 체크는 지급 없음")
    void ignoresStaleEvents() {
        UUID task = UUID.randomUUID();
        UUID todo = UUID.randomUUID();
        String taskKey = ExpRewards.key(ExpRewards.TASK_DONE, team, task);
        String todoKey = ExpRewards.key(ExpRewards.TODO_DONE, team, todo);

        rewards.on(new TaskReopened(org, team, task, 3));
        rewards.on(new TaskCompleted(org, team, task, member, TaskPriority.URGENT, 2));
        rewards.on(new TodoUnchecked(org, team, todo, member, today(), 2));
        rewards.on(new TodoChecked(org, team, todo, member, today(), 1));

        assertThat(amounts(taskKey)).isEmpty();
        assertThat(amounts(todoKey)).isEmpty();
        assertThat(keyVersion(taskKey)).isEqualTo(3);
        assertThat(keyVersion(todoKey)).isEqualTo(2);
    }

    @Test
    @DisplayName("RULE-EXP-07·RULE-TASK-09: 다시 완료가 되돌리기보다 먼저 와도 최신 완료의 담당자만 EXP, 같은 상태는 그대로, 담당자 없는 최신 완료는 회수")
    void followsLatestCompletionOutOfOrder() {
        UUID task = UUID.randomUUID();
        String key = ExpRewards.key(ExpRewards.TASK_DONE, team, task);

        rewards.on(new TaskCompleted(org, team, task, member, TaskPriority.URGENT, 2));
        rewards.on(new TaskCompleted(org, team, task, other, TaskPriority.URGENT, 6));
        rewards.on(new TaskReopened(org, team, task, 4));
        assertThat(amounts(key)).containsExactly(20, -20, 20);
        assertThat(accountsOf(key)).containsExactly(member, member, other);

        rewards.on(new TaskCompleted(org, team, task, other, TaskPriority.URGENT, 8));
        assertThat(amounts(key)).containsExactly(20, -20, 20);
        rewards.on(new TaskCompleted(org, team, task, other, TaskPriority.LOW, 10));
        assertThat(amounts(key)).containsExactly(20, -20, 20, -20, 10);
        rewards.on(new TaskCompleted(org, team, task, null, TaskPriority.LOW, 12));
        assertThat(amounts(key)).containsExactly(20, -20, 20, -20, 10, -10);

        assertThat(keyVersion(key)).isEqualTo(12);
        assertThat(progress(member).totalExp()).isZero();
        assertThat(progress(other).totalExp()).isZero();
    }

    @Test
    @DisplayName("RULE-EXP-07·08: 체크 풀기보다 다른 날의 체크가 먼저 와도 그날로 다시 지급, 원래 지급의 회수는 원래 날짜")
    void followsLatestCheckDayOutOfOrder() {
        UUID todo = UUID.randomUUID();
        LocalDate today = today();
        LocalDate yesterday = today.minusDays(1);

        rewards.on(new TodoChecked(org, team, todo, member, yesterday, 1));
        rewards.on(new TodoChecked(org, team, todo, member, today, 3));
        rewards.on(new TodoUnchecked(org, team, todo, member, yesterday, 2));

        assertThat(amounts(todoKey(todo))).containsExactly(2, -2, 2);
        assertThat(occurredOn(todoKey(todo))).containsExactly(yesterday, yesterday, today);
        assertThat(progress(member).totalExp()).isEqualTo(2);
    }

    @Test
    @DisplayName("RULE-TEST-12·RULE-EXP-04·08: 할 일 11번째 체크부터 EXP 없음, 체크를 풀면 회수, 가져온 할 일로 다시 체크해도 한 몫")
    void capsTodoChecks() {
        LocalDate today = today();
        List<UUID> todos = new ArrayList<>();
        for (int i = 0; i < 11; i++) {
            UUID todo = UUID.randomUUID();
            todos.add(todo);
            rewards.on(new TodoChecked(org, team, todo, member, today, 1));
        }
        assertThat(amounts(todoKey(todos.get(10)))).isEmpty();
        assertThat(progress(member).totalExp()).isEqualTo(20);

        rewards.on(new TodoUnchecked(org, team, todos.get(10), member, today, 2));
        assertThat(amounts(todoKey(todos.get(10)))).isEmpty();
        rewards.on(new TodoUnchecked(org, team, todos.get(0), member, today, 2));
        assertThat(amounts(todoKey(todos.get(0)))).containsExactly(2, -2);
        rewards.on(new TodoChecked(org, team, todos.get(10), member, today, 3));
        assertThat(amounts(todoKey(todos.get(10)))).containsExactly(2);
        assertThat(progress(member).totalExp()).isEqualTo(20);

        UUID carried = UUID.randomUUID();
        LocalDate yesterday = today.minusDays(1);
        rewards.on(new TodoChecked(org, team, carried, member, yesterday, 1));
        rewards.on(new TodoUnchecked(org, team, carried, member, yesterday, 2));
        rewards.on(new TodoChecked(org, team, carried, member, today, 4));
        rewards.on(new TodoChecked(org, team, carried, member, today, 4));
        assertThat(amounts(todoKey(carried))).containsExactly(2, -2);
        assertThat(occurredOn(todoKey(carried))).containsExactly(yesterday, yesterday);

        rewards.on(new TodoUnchecked(org, team, todos.get(1), member, today, 2));
        rewards.on(new TodoChecked(org, team, carried, member, today, 6));
        assertThat(amounts(todoKey(carried))).containsExactly(2, -2, 2);
        assertThat(progress(member).totalExp()).isEqualTo(20);
    }

    @Test
    @DisplayName("RULE-TEST-13·RULE-EXP-06: 모듈을 끄면 그 출처의 지급·회수가 멈추고 기존 EXP는 남음, 다시 켜면 이어서 지급")
    void stopsWhenModuleIsOff() {
        setModule(true);
        ledger.grant(fakeGrant("a", 5));
        setModule(false);
        ledger.grant(fakeGrant("b", 5));
        ledger.revoke(new Revoke(org, team, FakeExpModule.SOURCE, "FAKE_EXP:a", null));
        assertThat(progress(member).totalExp()).isEqualTo(5);
        assertThat(amounts("FAKE_EXP:b")).isEmpty();

        setModule(true);
        ledger.grant(fakeGrant("b", 5));
        ledger.revoke(new Revoke(org, team, FakeExpModule.SOURCE, "FAKE_EXP:a", null));
        assertThat(amounts("FAKE_EXP:a")).containsExactly(5, -5);
        assertThat(amounts("FAKE_EXP:b")).containsExactly(5);
        assertThat(progress(member).totalExp()).isEqualTo(5);
    }

    @Test
    @DisplayName("RULE-TEST-14·RULE-LVL-03·05: 한 번에 여러 레벨이 오르면 모든 보상이 열리고, 회수 뒤에도 레벨이 내려가지 않음")
    void levelsNeverDrop() {
        ledger.grant(new Grant(org, team, member, "TEST_BULK", "TEST_BULK:1", 700, null, null, null));
        assertThat(progress(member)).isEqualTo(new Progress(700, 5, YearMonth.now(SEOUL).toString(), 700));
        assertThat(unlockedLevels(member)).containsExactly(2, 3, 4, 5);
        assertThat(events.stream(LevelUp.class).toList()).containsExactly(new LevelUp(org, team, member, 1, 5));

        ledger.revoke(new Revoke(org, team, "TEST_BULK", "TEST_BULK:1", null));
        assertThat(progress(member)).isEqualTo(new Progress(0, 5, YearMonth.now(SEOUL).toString(), 0));
        ledger.grant(new Grant(org, team, member, "TEST_BULK", "TEST_BULK:2", 1_000, null, null, null));
        assertThat(progress(member).level()).isEqualTo(6);
        assertThat(unlockedLevels(member)).containsExactly(2, 3, 4, 5, 6);
        assertThat(events.stream(LevelUp.class).toList()).hasSize(2).last()
                .isEqualTo(new LevelUp(org, team, member, 5, 6));
    }

    @Test
    @DisplayName("RULE-EXP-08·RULE-SEA-02: 지난 시즌 날짜의 지급·회수는 누적 EXP만 바꾸고 이번 시즌 EXP는 그대로, 회수는 원래 지급의 시즌")
    void keepsSeasonOfOriginalGrant() {
        LocalDate lastMonth = today().minusMonths(1);
        UUID todo = UUID.randomUUID();
        rewards.on(new TodoChecked(org, team, todo, member, lastMonth, 1));
        rewards.on(new TodoChecked(org, team, UUID.randomUUID(), member, today(), 1));
        assertThat(progress(member)).isEqualTo(new Progress(4, 1, YearMonth.now(SEOUL).toString(), 2));

        rewards.on(new TodoUnchecked(org, team, todo, member, lastMonth, 2));
        assertThat(progress(member)).isEqualTo(new Progress(2, 1, YearMonth.now(SEOUL).toString(), 2));
        assertThat(jdbc.sql("SELECT season FROM exp_ledger WHERE idempotency_key = :key ORDER BY seq")
                .param("key", todoKey(todo)).query(String.class).list())
                .containsExactly(YearMonth.from(lastMonth).toString(), YearMonth.from(lastMonth).toString());
    }

    @Test
    @DisplayName("RULE-EXP-05: 같은 출석 지급 10개를 동시에 해도 원장 1건")
    void grantsOnceUnderConcurrency() throws Exception {
        warmUp();
        AttendanceRecorded recorded = new AttendanceRecorded(org, team, member, today(), Instant.now(), 1, today());
        concurrently(10, i -> rewards.on(recorded));

        assertThat(amounts(ExpRewards.key(ExpRewards.ATTENDANCE, team, member, today()))).containsExactly(10);
        assertThat(progress(member).totalExp()).isEqualTo(11);
    }

    @Test
    @DisplayName("RULE-EXP-05·07: 같은 할 일의 체크·풀기를 판 순서와 상관없이 동시에 보내도 마지막 판의 상태와 같고, 키 합은 0 또는 한 몫")
    void followsLatestVersionUnderConcurrency() throws Exception {
        UUID todo = UUID.randomUUID();
        LocalDate today = today();
        warmUp();
        rewards.on(new TodoUnchecked(org, team, todo, member, today, 0));
        assertThat(keyVersion(todoKey(todo))).isZero();
        concurrently(9, i -> {
            int version = i + 1;
            if (version % 2 == 1) {
                rewards.on(new TodoChecked(org, team, todo, member, today, version));
            }
            else {
                rewards.on(new TodoUnchecked(org, team, todo, member, today, version));
            }
        });

        assertThat(amounts(todoKey(todo)).stream().mapToInt(Integer::intValue).sum()).isEqualTo(2);
        assertThat(keyVersion(todoKey(todo))).isEqualTo(9);
        assertThat(progress(member).totalExp()).isEqualTo(3);
    }

    @Test
    @DisplayName("RULE-EXP-04·05: 서로 다른 할 일 12개를 동시에 체크하면 하루 상한 10개만 지급")
    void capsUnderConcurrency() throws Exception {
        LocalDate today = today();
        warmUp();
        List<UUID> todos = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            UUID todo = UUID.randomUUID();
            todos.add(todo);
            rewards.on(new TodoUnchecked(org, team, todo, member, today, 0));
            assertThat(keyVersion(todoKey(todo))).isZero();
        }
        concurrently(12, i -> rewards.on(new TodoChecked(org, team, todos.get(i), member, today, 1)));

        assertThat(jdbc.sql("SELECT COUNT(*) FROM exp_ledger WHERE account_id = :account AND source = :source")
                .param("account", member.toString()).param("source", ExpRewards.TODO_DONE).query(Integer.class)
                .single()).isEqualTo(10);
        assertThat(progress(member).totalExp()).isEqualTo(21);
    }

    private interface Action {

        void run(int index) throws Exception;

    }

    private void concurrently(int count, Action action) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(count);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                int index = i;
                futures.add(pool.submit(() -> {
                    start.await();
                    action.run(index);
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> future : futures) {
                future.get(30, TimeUnit.SECONDS);
            }
        }
        finally {
            pool.shutdownNow();
        }
    }

    private void warmUp() {
        ledger.grant(new Grant(org, team, member, "TEST_WARM_UP", "TEST_WARM_UP:1", 1, null, null, null));
        assertThat(progress(member).totalExp()).isOne();
    }

    private Grant fakeGrant(String id, int amount) {
        return new Grant(org, team, member, FakeExpModule.SOURCE, "FAKE_EXP:" + id, amount, null, null, null);
    }

    private void setModule(boolean enabled) {
        int updated = jdbc.sql("UPDATE team_module_state SET enabled = :enabled WHERE team_id = :team"
                        + " AND module_key = :key")
                .param("enabled", enabled).param("team", team.toString()).param("key", FakeExpModule.KEY).update();
        if (updated == 0) {
            jdbc.sql("""
                            INSERT INTO team_module_state (id, team_id, module_key, enabled, changed_by, changed_at)
                            VALUES (:id, :team, :key, :enabled, NULL, :now)
                            """)
                    .param("id", UUID.randomUUID().toString()).param("team", team.toString())
                    .param("key", FakeExpModule.KEY).param("enabled", enabled)
                    .param("now", LocalDateTime.now(ZoneOffset.UTC)).update();
        }
    }

    private void publish(Object event) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> publisher.publishEvent(event));
    }

    private static LocalDate today() {
        return LocalDate.now(SEOUL);
    }

    private String todoKey(UUID todo) {
        return ExpRewards.key(ExpRewards.TODO_DONE, team, todo);
    }

    private List<Integer> amounts(String key) {
        return jdbc.sql("SELECT amount FROM exp_ledger WHERE team_id = :team AND idempotency_key = :key ORDER BY seq")
                .param("team", team.toString()).param("key", key).query(Integer.class).list();
    }

    private List<Integer> seqs(String key) {
        return jdbc.sql("SELECT seq FROM exp_ledger WHERE team_id = :team AND idempotency_key = :key ORDER BY seq")
                .param("team", team.toString()).param("key", key).query(Integer.class).list();
    }

    private List<UUID> accountsOf(String key) {
        return jdbc.sql("SELECT account_id FROM exp_ledger WHERE team_id = :team AND idempotency_key = :key"
                        + " ORDER BY seq")
                .param("team", team.toString()).param("key", key)
                .query((rs, rowNum) -> UUID.fromString(rs.getString(1))).list();
    }

    private List<LocalDate> occurredOn(String key) {
        return jdbc.sql("SELECT occurred_on FROM exp_ledger WHERE team_id = :team AND idempotency_key = :key"
                        + " ORDER BY seq")
                .param("team", team.toString()).param("key", key)
                .query((rs, rowNum) -> rs.getDate(1).toLocalDate()).list();
    }

    private Integer keyVersion(String key) {
        return jdbc.sql("SELECT source_version FROM exp_key_state WHERE team_id = :team AND idempotency_key = :key")
                .param("team", team.toString()).param("key", key).query(Integer.class).optional().orElse(null);
    }

    private record Progress(int totalExp, int level, String season, int seasonExp) {
    }

    private Progress progress(UUID account) {
        return jdbc.sql("SELECT total_exp, level, season, season_exp FROM member_progress WHERE team_id = :team"
                        + " AND account_id = :account")
                .param("team", team.toString()).param("account", account.toString())
                .query((rs, rowNum) -> new Progress(rs.getInt(1), rs.getInt(2), rs.getString(3), rs.getInt(4)))
                .optional().orElse(new Progress(0, 1, null, 0));
    }

    private List<Integer> unlockedLevels(UUID account) {
        return jdbc.sql("SELECT level FROM level_reward_unlock WHERE team_id = :team AND account_id = :account"
                        + " ORDER BY level")
                .param("team", team.toString()).param("account", account.toString()).query(Integer.class).list();
    }

    private String createTeam() throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "개발 팀");
        body.put("visibility", "PRIVATE");
        body.put("jobTypeId", jdbc.sql("SELECT id FROM job_type WHERE org_id = :org AND name = '개발'")
                .param("org", org.toString()).query(String.class).single());
        body.put("firstAdminAccountId", orgAdmin.toString());
        return json(perform(post("/api/orgs/" + org + "/teams")
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON).content(jsonMapper.writeValueAsString(body))), 201)
                .get("teamId").asString();
    }

    private MockHttpServletResponse createOrg() throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "새벽 서재");
        body.put("visibility", "PRIVATE");
        body.put("timeZone", "Asia/Seoul");
        body.put("firstTeam", Map.of("name", "첫 팀", "jobTypeKey", "basic"));
        return perform(post("/api/orgs").header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON).content(jsonMapper.writeValueAsString(body)));
    }

    private MockHttpServletResponse perform(MockHttpServletRequestBuilder request) throws Exception {
        return mockMvc.perform(request.with(authentication(new AccountAuthentication(orgAdmin, Instant.now())))
                .with(csrfToken())).andReturn().getResponse();
    }

    private JsonNode json(MockHttpServletResponse response, int status) throws Exception {
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
        return jsonMapper.readTree(response.getContentAsString());
    }

    private UUID newAccount(String name) {
        return accounts.createWithConsent(new GoogleProfile("sub-" + name + "-" + UUID.randomUUID(),
                name + "@example.com", name, null, null), "v1", "v1", Instant.now());
    }

}
