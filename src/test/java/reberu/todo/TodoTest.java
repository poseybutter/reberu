package reberu.todo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static reberu.TestCsrf.csrfToken;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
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
import reberu.LockWaits;
import reberu.TestcontainersConfiguration;
import reberu.core.access.MembershipDirectory.Role;
import reberu.core.access.TeamContext;
import reberu.core.account.Accounts;
import reberu.core.account.GoogleProfile;
import reberu.core.auth.security.AccountAuthentication;
import reberu.core.support.ErrorCode;
import reberu.core.support.ReberuException;
import reberu.todo.service.TodoService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@RecordApplicationEvents
class TodoTest {

    private static final List<String> TABLES = List.of("todo", "org_activity_log", "team_activity_log",
            "team_membership", "team", "job_type", "org_membership", "organization", "api_idempotency_key",
            "account_consent", "account");

    private static final String SUPPLEMENTARY = Character.toString(0x20000);

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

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
    TodoService todos;

    @Autowired
    PlatformTransactionManager transactionManager;

    @Autowired
    DataSource dataSource;

    private UUID orgAdmin;
    private UUID teamAdmin;
    private UUID member;
    private UUID viewer;
    private UUID guest;
    private String orgId;
    private String teamId;
    private String otherTeamId;

    @BeforeEach
    void setUp() throws Exception {
        for (String table : TABLES) {
            jdbc.sql("DELETE FROM " + table).update();
        }
        orgAdmin = newAccount("orgadmin");
        teamAdmin = newAccount("teamadmin");
        member = newAccount("member");
        viewer = newAccount("viewer");
        guest = newAccount("guest");
        orgId = json(createOrg(), 201).get("orgId").asString();
        insertOrgMembership(teamAdmin, "MEMBER");
        insertOrgMembership(member, "MEMBER");
        insertOrgMembership(viewer, "MEMBER");
        insertOrgMembership(guest, "GUEST");
        teamId = createTeam("개발 팀", teamAdmin);
        otherTeamId = createTeam("디자인 팀", teamAdmin);
        insertTeamMembership(teamId, member, "TEAM_MEMBER", null);
        insertTeamMembership(otherTeamId, member, "TEAM_MEMBER", null);
        insertTeamMembership(teamId, viewer, "VIEWER", null);
        insertTeamMembership(teamId, guest, "TEAM_MEMBER", LocalDateTime.now(ZoneOffset.UTC).plusDays(3));
    }

    @Test
    @DisplayName("RULE-TODO-01·08·10: 만들기 201, 날짜 없으면 조직 시간대의 오늘, 목록 끝에 붙음, 같은 키는 같은 응답, 30일 뒤까지만, 활동 기록 없음")
    void createsAndLists() throws Exception {
        LocalDate today = today();
        String key = UUID.randomUUID().toString();
        MockHttpServletResponse first = create(Map.of("content", " 아침 산책 "), key, member);
        String walk = json(first, 201).get("todoId").asString();
        MockHttpServletResponse again = create(Map.of("content", " 아침 산책 "), key, member);
        assertThat(again.getStatus()).isEqualTo(201);
        assertThat(again.getContentAsString()).isEqualTo(first.getContentAsString());
        String read = json(create("책 읽기", member), 201).get("todoId").asString();
        String later = json(create(Map.of("content", "편지 쓰기", "day", today.plusDays(30).toString()),
                UUID.randomUUID().toString(), member), 201).get("todoId").asString();

        JsonNode day = json(perform(get(path()), member), 200);
        assertThat(day.get("day").asString()).isEqualTo(today.toString());
        assertThat(ids(day)).containsExactly(walk, read);
        JsonNode item = day.get("items").get(0);
        assertThat(item.get("content").asString()).isEqualTo("아침 산책");
        assertThat(item.get("day").asString()).isEqualTo(today.toString());
        assertThat(item.get("done").asBoolean()).isFalse();
        assertThat(item.get("doneOn").isNull()).isTrue();
        assertThat(item.get("sortOrder").asInt()).isZero();
        assertThat(item.get("version").asInt()).isZero();
        assertThat(day.get("items").get(1).get("sortOrder").asInt()).isOne();
        assertThat(ids(json(perform(get(path() + "?day=" + today.plusDays(30)), member), 200)))
                .containsExactly(later);

        assertThat(fields(create(Map.of("content", "너무 먼 날", "day", today.plusDays(31).toString()),
                UUID.randomUUID().toString(), member))).containsExactly("day:NOT_ALLOWED_VALUE");
        assertThat(fields(create(Map.of("content", "지난 날", "day", today.minusDays(1).toString()),
                UUID.randomUUID().toString(), member))).containsExactly("day:NOT_ALLOWED_VALUE");
        assertThat(perform(post(path()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"content\":\"키 없음\"}"), member).getStatus()).isEqualTo(400);
        assertThat(count("SELECT COUNT(*) FROM todo")).isEqualTo(3);
        assertThat(count("SELECT COUNT(*) FROM team_activity_log WHERE action LIKE 'TODO%'")).isZero();
        assertThat(count("SELECT COUNT(*) FROM org_activity_log WHERE action LIKE 'TODO%'")).isZero();
    }

    @Test
    @DisplayName("RULE-TODO-02·RULE-TEST-01: 내용 빈칸·없음·201자·줄바꿈·보이지 않는 문자 400, 200자는 코드 포인트로 세고 앞뒤 공백 정리")
    void validatesContent() throws Exception {
        assertThat(fields(create(" ", member))).containsExactly("content:REQUIRED");
        assertThat(fields(create(new LinkedHashMap<>(), UUID.randomUUID().toString(), member)))
                .containsExactly("content:REQUIRED");
        assertThat(fields(create("가".repeat(201), member))).containsExactly("content:TOO_LONG");
        assertThat(fields(create("첫\n할 일", member))).containsExactly("content:INVALID_FORMAT");
        assertThat(fields(create("첫​할 일", member))).containsExactly("content:INVALID_FORMAT");
        assertThat(fields(create("첫\u2028할 일", member))).containsExactly("content:INVALID_FORMAT");
        assertThat(fields(create("첫\u2029할 일", member))).containsExactly("content:INVALID_FORMAT");
        assertThat(count("SELECT COUNT(*) FROM todo")).isZero();

        assertThat(create(SUPPLEMENTARY.repeat(200), member).getStatus()).isEqualTo(201);
        assertThat(create("  " + "가".repeat(200) + "  ", member).getStatus()).isEqualTo(201);
    }

    @Test
    @DisplayName("RULE-TODO-08: 오늘은 조직 시간대로 정하고, 조직 시간대를 바꾸면 그 시간대의 오늘에 만듦")
    void usesOrgTimeZone() throws Exception {
        for (String zone : List.of("Pacific/Kiritimati", "Pacific/Pago_Pago")) {
            jdbc.sql("UPDATE organization SET time_zone = :zone WHERE id = :id")
                    .param("zone", zone).param("id", orgId).update();
            LocalDate before = LocalDate.now(ZoneId.of(zone));
            String id = json(create(zone, member), 201).get("todoId").asString();
            LocalDate after = LocalDate.now(ZoneId.of(zone));
            assertThat(jdbc.sql("SELECT day FROM todo WHERE id = :id").param("id", id).query(LocalDate.class)
                    .single()).as(zone).isIn(before, after);
            assertThat(json(perform(get(path()), member), 200).get("day").asString()).as(zone)
                    .isIn(before.toString(), after.toString());
        }
    }

    @Test
    @DisplayName("RULE-TODO-06:남의 할 일은 팀 관리자에게도 안 보이고 고치기·체크·가져오기·지우기 404, 다른 팀 경로로도 404, 그대로 남음")
    void hidesOthersTodos() throws Exception {
        String mine = json(create("내 할 일", member), 201).get("todoId").asString();
        String past = insertTodo(member, teamId, today().minusDays(1), "어제 할 일", false, 0);

        assertThat(json(perform(get(path()), teamAdmin), 200).get("items")).isEmpty();
        assertThat(json(perform(get(path() + "/overdue"), teamAdmin), 200).get("items")).isEmpty();
        for (UUID actor : List.of(teamAdmin, viewer)) {
            assertThat(code(update(mine, 0, "남이 고침", actor), 404)).isEqualTo("NOT_FOUND");
            assertThat(code(done(mine, true, actor), 404)).isEqualTo("NOT_FOUND");
            assertThat(code(perform(post(path() + "/" + past + "/move-to-today"), actor), 404))
                    .isEqualTo("NOT_FOUND");
            assertThat(code(perform(delete(path() + "/" + mine), actor), 404)).isEqualTo("NOT_FOUND");
        }
        String other = "/api/teams/" + otherTeamId + "/todos/" + mine;
        assertThat(code(perform(patch(other).contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\":0,\"content\":\"다른 팀\"}"), member), 404)).isEqualTo("NOT_FOUND");
        assertThat(code(perform(put(other + "/done").contentType(MediaType.APPLICATION_JSON)
                .content("{\"done\":true}"), member), 404)).isEqualTo("NOT_FOUND");
        assertThat(code(perform(delete(other), member), 404)).isEqualTo("NOT_FOUND");
        assertThat(json(perform(get("/api/teams/" + otherTeamId + "/todos"), member), 200).get("items")).isEmpty();
        assertThat(code(reorder(today(), List.of(mine), teamAdmin), 400)).isEqualTo("INVALID_REQUEST");

        assertThat(jdbc.sql("""
                        SELECT CONCAT(content, ':', CASE WHEN done THEN 'done' ELSE 'open' END, ':',
                            CASE WHEN deleted_at IS NULL THEN 'kept' ELSE 'deleted' END) FROM todo WHERE id = :id
                        """).param("id", mine).query(String.class).single()).isEqualTo("내 할 일:open:kept");
        assertThat(events.stream(TodoChecked.class)).isEmpty();
    }

    @Test
    @DisplayName("RULE-TODO-07·TEN-PERM-02: 팀 멤버십이 있는 팀 관리자·팀원·읽기 전용·손님은 쓰고, 팀 멤버십 없는 조직 관리자는 읽기·쓰기 모두 403")
    void requiresTeamMembership() throws Exception {
        for (UUID actor : List.of(teamAdmin, member, viewer, guest)) {
            assertThat(create("내 할 일", actor).getStatus()).isEqualTo(201);
            assertThat(json(perform(get(path()), actor), 200).get("items")).hasSize(1);
        }
        assertThat(code(perform(get(path()), orgAdmin), 403)).isEqualTo("FORBIDDEN_ACTION");
        assertThat(code(perform(get(path() + "/overdue"), orgAdmin), 403)).isEqualTo("FORBIDDEN_ACTION");
        assertThat(code(create("조직 관리자", orgAdmin), 403)).isEqualTo("FORBIDDEN_ACTION");
        assertThat(count("SELECT COUNT(*) FROM todo")).isEqualTo(4);

        insertTeamMembership(teamId, orgAdmin, "VIEWER", null);
        assertThat(create("이제 멤버", orgAdmin).getStatus()).isEqualTo(201);
    }

    @Test
    @DisplayName("RULE-TODO-09: 그날 지우지 않은 할 일 50개면 만들기·오늘로 가져오기 409 LIMIT_EXCEEDED, 지운 할 일·다른 날·다른 사람은 세지 않음")
    void limitsFiftyPerDay() throws Exception {
        LocalDate today = today();
        for (int i = 0; i < TodoService.DAY_MAX - 1; i++) {
            insertTodo(member, teamId, today, "할 일 " + i, i % 2 == 0, i);
        }
        insertTodo(viewer, teamId, today, "남의 할 일", false, 0);
        insertTodo(member, otherTeamId, today, "다른 팀", false, 0);
        insertTodo(member, teamId, today.plusDays(1), "내일", false, 0);
        String past = insertTodo(member, teamId, today.minusDays(1), "어제", false, 0);
        String fiftieth = json(create("50번째", member), 201).get("todoId").asString();

        assertThat(code(create("51번째", member), 409)).isEqualTo("LIMIT_EXCEEDED");
        assertThat(code(perform(post(path() + "/" + past + "/move-to-today"), member), 409))
                .isEqualTo("LIMIT_EXCEEDED");
        assertThat(count("SELECT COUNT(*) FROM todo WHERE account_id = '" + member + "' AND team_id = '" + teamId
                + "' AND day = '" + today + "'")).isEqualTo(TodoService.DAY_MAX);

        assertThat(perform(delete(path() + "/" + fiftieth), member).getStatus()).isEqualTo(204);
        assertThat(create("다시 50번째", member).getStatus()).isEqualTo(201);
        assertThat(code(create("다시 51번째", member), 409)).isEqualTo("LIMIT_EXCEEDED");
    }

    @Test
    @DisplayName("RULE-TODO-09: 팀 행을 잠근 다른 트랜잭션이 50번째를 넣는 동안 시작한 만들기는 잠금을 기다린 뒤 409 LIMIT_EXCEEDED")
    void serializesLimitOnTeamLock() throws Exception {
        LocalDate today = today();
        for (int i = 0; i < TodoService.DAY_MAX - 1; i++) {
            insertTodo(member, teamId, today, "할 일 " + i, false, i);
        }
        TeamContext judged = new TeamContext(UUID.fromString(teamId), UUID.fromString(orgId), member,
                Role.TEAM_MEMBER, false, false);
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread holder = new Thread(() -> {
            try {
                new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                    jdbc.sql("SELECT state FROM organization WHERE id = :id FOR UPDATE").param("id", orgId)
                            .query(String.class).single();
                    jdbc.sql("SELECT state FROM team WHERE id = :id FOR UPDATE").param("id", teamId)
                            .query(String.class).single();
                    insertTodo(member, teamId, today, "먼저 넣은 50번째", false, TodoService.DAY_MAX - 1);
                    held.countDown();
                    try {
                        if (!release.await(30, TimeUnit.SECONDS)) {
                            throw new IllegalStateException("잠금 해제 신호 시간 초과");
                        }
                    }
                    catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException("잠금 해제 대기 중단", interrupted);
                    }
                });
            }
            catch (RuntimeException failed) {
                failure.set(failed);
            }
        });
        holder.start();
        assertThat(held.await(10, TimeUnit.SECONDS)).as("잠금 쥐기").isTrue();
        CompletableFuture<ErrorCode> created;
        try {
            created = CompletableFuture.supplyAsync(() -> rejection(() -> todos.create(judged, null, "동시 50번째")),
                    runnable -> new Thread(runnable).start());
            LockWaits.await(dataSource, 1, created, "todos.create 팀 잠금 대기");
        }
        finally {
            release.countDown();
            holder.join(TimeUnit.SECONDS.toMillis(30));
        }

        assertThat(holder.isAlive()).as("잠금 쥔 트랜잭션 종료").isFalse();
        assertThat(failure.get()).isNull();
        assertThat(created.get(30, TimeUnit.SECONDS)).isEqualTo(ErrorCode.LIMIT_EXCEEDED);
        assertThat(count("SELECT COUNT(*) FROM todo")).isEqualTo(TodoService.DAY_MAX);
    }

    @Test
    @DisplayName("RULE-TODO-04·11: 지난 할 일은 끝내지 않은 지난 날짜만 최근 날짜부터 커서로, 오늘로 가져오면 날짜만 바꿔 오늘 끝에 붙고 새로 만들지 않음, 끝낸·오늘·미래 할 일은 409")
    void listsAndMovesOverdue() throws Exception {
        LocalDate today = today();
        String older = insertTodo(member, teamId, today.minusDays(3), "사흘 전", false, 0);
        String yesterdaySecond = insertTodo(member, teamId, today.minusDays(1), "어제 둘째", false, 1);
        String yesterdayFirst = insertTodo(member, teamId, today.minusDays(1), "어제 첫째", false, 0);
        String finished = insertTodo(member, teamId, today.minusDays(2), "끝낸 일", true, 0);
        String removed = insertTodo(member, teamId, today.minusDays(2), "지운 일", false, 1);
        jdbc.sql("UPDATE todo SET deleted_at = :now WHERE id = :id")
                .param("now", LocalDateTime.now(ZoneOffset.UTC)).param("id", removed).update();
        insertTodo(viewer, teamId, today.minusDays(1), "남의 지난 일", false, 0);
        String todayItem = json(create("오늘 일", member), 201).get("todoId").asString();
        String future = json(create(Map.of("content", "내일 일", "day", today.plusDays(1).toString()),
                UUID.randomUUID().toString(), member), 201).get("todoId").asString();

        List<String> seen = new ArrayList<>();
        String cursor = null;
        do {
            JsonNode page = json(perform(get(path() + "/overdue?limit=2" + (cursor == null ? "" : "&cursor="
                    + cursor)), member), 200);
            seen.addAll(ids(page));
            cursor = page.get("nextCursor").isNull() ? null : page.get("nextCursor").asString();
        }
        while (cursor != null);
        assertThat(seen).containsExactly(yesterdayFirst, yesterdaySecond, older);
        assertThat(code(perform(get(path() + "/overdue?cursor=garbage"), member), 400)).isEqualTo("INVALID_REQUEST");
        assertThat(perform(get(path() + "/overdue?limit=0"), member).getStatus()).isEqualTo(400);
        assertThat(perform(get(path() + "/overdue?limit=101"), member).getStatus()).isEqualTo(400);

        JsonNode moved = json(perform(post(path() + "/" + older + "/move-to-today"), member), 200);
        assertThat(moved.get("id").asString()).isEqualTo(older);
        assertThat(moved.get("day").asString()).isEqualTo(today.toString());
        assertThat(moved.get("sortOrder").asInt()).isOne();
        assertThat(ids(json(perform(get(path()), member), 200))).containsExactly(todayItem, older);
        assertThat(ids(json(perform(get(path() + "/overdue"), member), 200)))
                .containsExactly(yesterdayFirst, yesterdaySecond);
        assertThat(count("SELECT COUNT(*) FROM todo")).isEqualTo(8);

        for (String rejected : List.of(finished, todayItem, future, older)) {
            assertThat(code(perform(post(path() + "/" + rejected + "/move-to-today"), member), 409)).as(rejected)
                    .isEqualTo("ALREADY_PROCESSED");
        }
        assertThat(code(perform(post(path() + "/" + removed + "/move-to-today"), member), 404))
                .isEqualTo("NOT_FOUND");
    }

    @Test
    @DisplayName("RULE-TODO-13: 내용 고치기는 version이 맞을 때만, 어긋나면 409 VERSION_CONFLICT, 없으면 400, 내용 빈칸·201자·줄바꿈 400, 같은 내용이면 version 그대로")
    void updatesWithVersion() throws Exception {
        String id = json(create("처음 내용", member), 201).get("todoId").asString();

        JsonNode updated = json(update(id, 0, " 고친 내용 ", member), 200);
        assertThat(updated.get("content").asString()).isEqualTo("고친 내용");
        assertThat(updated.get("version").asInt()).isOne();
        assertThat(code(update(id, 0, "옛 버전", member), 409)).isEqualTo("VERSION_CONFLICT");
        assertThat(perform(patch(path() + "/" + id).contentType(MediaType.APPLICATION_JSON)
                .content("{\"content\":\"버전 없음\"}"), member).getStatus()).isEqualTo(400);
        assertThat(fields(update(id, 1, " ", member))).containsExactly("content:REQUIRED");
        assertThat(fields(update(id, 1, "가".repeat(201), member))).containsExactly("content:TOO_LONG");
        assertThat(fields(update(id, 1, "줄\n바꿈", member))).containsExactly("content:INVALID_FORMAT");
        assertThat(json(update(id, 1, "고친 내용", member), 200).get("version").asInt()).isOne();
        assertThat(json(perform(get(path()), member), 200).get("items").get(0).get("content").asString())
                .isEqualTo("고친 내용");
    }

    @Test
    @DisplayName("RULE-TODO-12: 체크하면 오늘을 기록하고 TodoChecked, 같은 상태는 409, 풀거나 체크된 할 일을 지우면 체크한 날과 TodoUnchecked, 안 체크된 할 일 지우기는 이벤트 없음")
    void checksAndUnchecks() throws Exception {
        LocalDate today = today();
        String id = json(create("체크할 일", member), 201).get("todoId").asString();

        JsonNode checked = json(done(id, true, member), 200);
        assertThat(checked.get("done").asBoolean()).isTrue();
        assertThat(checked.get("doneOn").asString()).isEqualTo(today.toString());
        assertThat(code(done(id, true, member), 409)).isEqualTo("ALREADY_PROCESSED");
        assertThat(perform(put(path() + "/" + id + "/done").contentType(MediaType.APPLICATION_JSON)
                .content("{}"), member).getStatus()).isEqualTo(400);
        assertThat(events.stream(TodoChecked.class).toList()).containsExactly(new TodoChecked(
                UUID.fromString(orgId), UUID.fromString(teamId), UUID.fromString(id), member, today, 1));

        JsonNode unchecked = json(done(id, false, member), 200);
        assertThat(unchecked.get("done").asBoolean()).isFalse();
        assertThat(unchecked.get("doneOn").isNull()).isTrue();
        assertThat(code(done(id, false, member), 409)).isEqualTo("ALREADY_PROCESSED");

        String past = insertTodo(member, teamId, today.minusDays(2), "지난주 체크", true, 0);
        LocalDate pastDoneOn = today.minusDays(2);
        assertThat(perform(delete(path() + "/" + past), member).getStatus()).isEqualTo(204);
        String plain = json(create("그냥 지울 일", member), 201).get("todoId").asString();
        assertThat(perform(delete(path() + "/" + plain), member).getStatus()).isEqualTo(204);
        assertThat(code(perform(delete(path() + "/" + plain), member), 404)).isEqualTo("NOT_FOUND");

        assertThat(events.stream(TodoUnchecked.class).toList()).containsExactly(
                new TodoUnchecked(UUID.fromString(orgId), UUID.fromString(teamId), UUID.fromString(id), member,
                        today, 2),
                new TodoUnchecked(UUID.fromString(orgId), UUID.fromString(teamId), UUID.fromString(past), member,
                        pastDoneOn, 1));
        assertThat(events.stream(TodoChecked.class)).hasSize(1);
        assertThat(json(perform(get(path()), member), 200).get("items")).hasSize(1);
    }

    @Test
    @DisplayName("RULE-TODO-03·10: 순서 바꾸기는 그날 전체를 보낸 대로 저장하고 목록을 돌려줌, 빠지거나 더 있거나 겹치면 400이고 그대로")
    void reorders() throws Exception {
        LocalDate today = today();
        String a = json(create("가", member), 201).get("todoId").asString();
        String b = json(create("나", member), 201).get("todoId").asString();
        String c = json(create("다", member), 201).get("todoId").asString();
        String others = json(create("남의 것", viewer), 201).get("todoId").asString();

        JsonNode day = json(reorder(today, List.of(c, a, b), member), 200);
        assertThat(ids(day)).containsExactly(c, a, b);
        assertThat(ids(json(perform(get(path()), member), 200))).containsExactly(c, a, b);

        assertThat(fields(reorder(today, List.of(c, a), member))).containsExactly("todoIds:NOT_ALLOWED_VALUE");
        assertThat(fields(reorder(today, List.of(c, a, b, others), member)))
                .containsExactly("todoIds:NOT_ALLOWED_VALUE");
        assertThat(fields(reorder(today, List.of(c, a, a), member))).containsExactly("todoIds:NOT_ALLOWED_VALUE");
        assertThat(fields(reorder(today, List.of(c, a, others), member)))
                .containsExactly("todoIds:NOT_ALLOWED_VALUE");
        assertThat(fields(reorder(today, Arrays.asList(c, a, null), member)))
                .containsExactly("todoIds:NOT_ALLOWED_VALUE");
        assertThat(fields(reorder(today.plusDays(1), List.of(c, a, b), member)))
                .containsExactly("todoIds:NOT_ALLOWED_VALUE");
        assertThat(ids(json(perform(get(path()), member), 200))).containsExactly(c, a, b);
        assertThat(json(reorder(today.plusDays(1), List.of(), member), 200).get("items")).isEmpty();

        TeamContext judged = new TeamContext(UUID.fromString(teamId), UUID.fromString(orgId), member,
                Role.TEAM_MEMBER, false, false);
        assertThat(todos.reorder(judged, today.plusDays(2), List.of()).items()).isEmpty();
        assertThat(todos.reorder(judged, today, List.of(UUID.fromString(b), UUID.fromString(a), UUID.fromString(c)))
                .items()).extracting(TodoService.TodoView::id)
                .containsExactly(UUID.fromString(b), UUID.fromString(a), UUID.fromString(c));
        assertThatThrownBy(() -> todos.reorder(judged, today, List.of(UUID.fromString(a))))
                .isInstanceOfSatisfying(ReberuException.class,
                        e -> assertThat(e.code()).isEqualTo(ErrorCode.INVALID_REQUEST));
    }

    @Test
    @DisplayName("TEN-CTX-09: 보관된 팀에서 할 일 읽기는 되고 쓰기는 409 READ_ONLY")
    void archivedTeamIsReadOnly() throws Exception {
        String id = json(create("보관 전", member), 201).get("todoId").asString();
        assertThat(perform(post("/api/orgs/" + orgId + "/teams/" + teamId + "/archive"), orgAdmin).getStatus())
                .isEqualTo(204);

        assertThat(json(perform(get(path()), member), 200).get("items")).hasSize(1);
        assertThat(code(create("보관 뒤", member), 409)).isEqualTo("READ_ONLY");
        assertThat(code(done(id, true, member), 409)).isEqualTo("READ_ONLY");
        assertThat(code(perform(delete(path() + "/" + id), member), 409)).isEqualTo("READ_ONLY");
    }

    @Test
    @DisplayName("RULE-COM-05: 2000~2100년 밖의 날짜로 조회·순서 바꾸기는 400, 경계 날짜는 처리")
    void rejectsUnsupportedDates() throws Exception {
        for (String day : List.of("1999-12-31", "2101-01-01", "+999999999-01-01")) {
            assertThat(fields(perform(get(path()).param("day", day), member)))
                    .containsExactly("day:NOT_ALLOWED_VALUE");
            assertThat(fields(reorder(LocalDate.parse(day), List.of(), member)))
                    .containsExactly("day:NOT_ALLOWED_VALUE");
        }
        for (String day : List.of("2000-01-01", "2100-12-31")) {
            assertThat(json(perform(get(path()).param("day", day), member), 200).get("items")).isEmpty();
            assertThat(reorder(LocalDate.parse(day), List.of(), member).getStatus()).isEqualTo(200);
        }
    }

    private String path() {
        return "/api/teams/" + teamId + "/todos";
    }

    private static LocalDate today() {
        return LocalDate.now(SEOUL);
    }

    private MockHttpServletResponse create(String content, UUID actor) throws Exception {
        return create(Map.of("content", content), UUID.randomUUID().toString(), actor);
    }

    private MockHttpServletResponse create(Map<String, ?> body, String key, UUID actor) throws Exception {
        return perform(post(path()).header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON)
                .content(jsonMapper.writeValueAsString(body)), actor);
    }

    private MockHttpServletResponse update(String id, int version, String content, UUID actor) throws Exception {
        return perform(patch(path() + "/" + id).contentType(MediaType.APPLICATION_JSON)
                .content(jsonMapper.writeValueAsString(Map.of("version", version, "content", content))), actor);
    }

    private MockHttpServletResponse done(String id, boolean done, UUID actor) throws Exception {
        return perform(put(path() + "/" + id + "/done").contentType(MediaType.APPLICATION_JSON)
                .content(jsonMapper.writeValueAsString(Map.of("done", done))), actor);
    }

    private MockHttpServletResponse reorder(LocalDate day, List<String> ids, UUID actor) throws Exception {
        return perform(put(path() + "/order").contentType(MediaType.APPLICATION_JSON)
                .content(jsonMapper.writeValueAsString(Map.of("day", day.toString(), "todoIds", ids))), actor);
    }

    private String insertTodo(UUID account, String team, LocalDate day, String content, boolean done, int order) {
        String id = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        jdbc.sql("""
                        INSERT INTO todo (id, team_id, account_id, day, content, done, done_on, sort_order,
                            created_at, updated_at, deleted_at, version)
                        VALUES (:id, :team, :account, :day, :content, :done, :doneOn, :order, :now, :now, NULL, 0)
                        """)
                .param("id", id).param("team", team).param("account", account.toString()).param("day", day)
                .param("content", content).param("done", done).param("doneOn", done ? day : null)
                .param("order", order).param("now", now).update();
        return id;
    }

    private String createTeam(String name, UUID firstAdmin) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("visibility", "PRIVATE");
        body.put("jobTypeId", jdbc.sql("SELECT id FROM job_type WHERE org_id = :org AND name = '개발'")
                .param("org", orgId).query(String.class).single());
        body.put("firstAdminAccountId", firstAdmin.toString());
        return json(perform(post("/api/orgs/" + orgId + "/teams")
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON).content(jsonMapper.writeValueAsString(body)), orgAdmin), 201)
                .get("teamId").asString();
    }

    private MockHttpServletResponse createOrg() throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "새벽 서재");
        body.put("visibility", "PRIVATE");
        body.put("timeZone", "Asia/Seoul");
        body.put("firstTeam", Map.of("name", "첫 팀", "jobTypeKey", "basic"));
        return perform(post("/api/orgs").header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON).content(jsonMapper.writeValueAsString(body)), orgAdmin);
    }

    private MockHttpServletResponse perform(MockHttpServletRequestBuilder request, UUID actor) throws Exception {
        return mockMvc.perform(request.with(authentication(new AccountAuthentication(actor, Instant.now())))
                .with(csrfToken())).andReturn().getResponse();
    }

    private void insertOrgMembership(UUID account, String kind) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        jdbc.sql("""
                        INSERT INTO org_membership (id, org_id, account_id, kind, org_admin, state, joined_via,
                            expires_at, created_at, updated_at, version, admission_review)
                        VALUES (:id, :org, :account, :kind, FALSE, 'ACTIVE', 'INVITATION', :expires, :now, :now, 0,
                            FALSE)
                        """)
                .param("id", UUID.randomUUID().toString()).param("org", orgId).param("account", account.toString())
                .param("kind", kind).param("expires", "GUEST".equals(kind) ? now.plusDays(60) : null)
                .param("now", now).update();
    }

    private void insertTeamMembership(String team, UUID account, String role, LocalDateTime expiresAt) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        jdbc.sql("""
                        INSERT INTO team_membership (id, team_id, account_id, role, state, joined_via, expires_at,
                            created_at, updated_at, version)
                        VALUES (:id, :team, :account, :role, 'ACTIVE', 'DIRECT', :expires, :now, :now, 0)
                        """)
                .param("id", UUID.randomUUID().toString()).param("team", team).param("account", account.toString())
                .param("role", role).param("expires", expiresAt).param("now", now).update();
    }

    private static ErrorCode rejection(Runnable action) {
        try {
            action.run();
            return null;
        }
        catch (ReberuException rejected) {
            return rejected.code();
        }
    }

    private int count(String sql) {
        return jdbc.sql(sql).query(Integer.class).single();
    }

    private static List<String> ids(JsonNode page) {
        List<String> ids = new ArrayList<>();
        page.get("items").forEach(item -> ids.add(item.get("id").asString()));
        return ids;
    }

    private List<String> fields(MockHttpServletResponse response) throws Exception {
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(400);
        List<String> fields = new ArrayList<>();
        json(response).get("fields")
                .forEach(field -> fields.add(field.get("field").asString() + ":" + field.get("reason").asString()));
        return fields;
    }

    private String code(MockHttpServletResponse response, int status) throws Exception {
        return json(response, status).get("code").asString();
    }

    private JsonNode json(MockHttpServletResponse response) throws Exception {
        return jsonMapper.readTree(response.getContentAsString());
    }

    private JsonNode json(MockHttpServletResponse response, int status) throws Exception {
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
        return json(response);
    }

    private UUID newAccount(String name) {
        return accounts.createWithConsent(new GoogleProfile("sub-" + name + "-" + UUID.randomUUID(),
                name + "@example.com", name, null, null), "v1", "v1", Instant.now());
    }

}
