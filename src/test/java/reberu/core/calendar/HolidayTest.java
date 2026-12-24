package reberu.core.calendar;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static reberu.TestCsrf.csrfToken;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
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
import reberu.TestcontainersConfiguration;
import reberu.core.account.Accounts;
import reberu.core.account.GoogleProfile;
import reberu.core.auth.security.AccountAuthentication;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(properties = "reberu.calendar.max-holidays-per-year=3")
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@RecordApplicationEvents
class HolidayTest {

    private static final List<String> TABLES = List.of("org_holiday", "org_activity_log", "team_activity_log",
            "team_membership", "team", "job_type", "org_membership", "organization", "api_idempotency_key",
            "account_consent", "account");

    private static final String SUPPLEMENTARY = "𠀀";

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

    private UUID admin;
    private UUID member;
    private UUID outsider;
    private String orgId;

    @BeforeEach
    void setUp() throws Exception {
        for (String table : TABLES) {
            jdbc.sql("DELETE FROM " + table).update();
        }
        admin = newAccount("admin");
        member = newAccount("member");
        outsider = newAccount("outsider");
        orgId = json(createOrg(admin, "새벽 서재"), 201).get("orgId").asString();
        insertOrgMembership(orgId, member);
        events.clear();
    }

    @Test
    @DisplayName("더하기: 201, 이름 앞뒤 공백 정리, 넣은 사람 기록, 활동 기록은 날짜만, 변경 이벤트, 같은 키 다시 보내면 같은 응답")
    void addsHoliday() throws Exception {
        String key = UUID.randomUUID().toString();

        MockHttpServletResponse created = add("2027-01-01", " 새해 첫날 ", key);
        MockHttpServletResponse replayed = add("2027-01-01", " 새해 첫날 ", key);

        assertThat(created.getStatus()).isEqualTo(201);
        assertThat(replayed.getContentAsString()).isEqualTo(created.getContentAsString());
        String id = json(created).get("holidayId").asString();
        Map<String, Object> row = jdbc.sql("SELECT name, created_by FROM org_holiday WHERE id = :id")
                .param("id", id).query().singleRow();
        assertThat(row).containsEntry("name", "새해 첫날").containsEntry("created_by", admin.toString());
        assertThat(jdbc.sql("""
                        SELECT before_value, after_value FROM org_activity_log
                        WHERE org_id = :org AND action = 'HOLIDAY_ADDED' AND target_id = :id
                        """).param("org", orgId).param("id", id).query().singleRow())
                .containsEntry("before_value", null).containsEntry("after_value", "2027-01-01");
        assertThat(events.stream(HolidaysChanged.class).toList())
                .containsExactly(new HolidaysChanged(UUID.fromString(orgId), LocalDate.of(2027, 1, 1)));
    }

    @Test
    @DisplayName("목록: 그해 휴일만 날짜순, 넣은 사람 이름·version, 연도 없음·범위 밖은 400")
    void listsHolidaysOfYear() throws Exception {
        add("2027-05-05", "어린이 날");
        add("2027-01-01", "새해 첫날");
        add("2026-12-25", "겨울 쉬는 날");
        add("2028-01-01", "다음 해 첫날");

        JsonNode list = json(perform(get(path() + "?year=2027"), admin), 200);

        assertThat(list).hasSize(2);
        assertThat(list.get(0).get("day").asString()).isEqualTo("2027-01-01");
        assertThat(list.get(0).get("name").asString()).isEqualTo("새해 첫날");
        assertThat(list.get(0).get("createdByName").asString()).isEqualTo("admin");
        assertThat(list.get(0).get("version").asInt()).isZero();
        assertThat(list.get(1).get("day").asString()).isEqualTo("2027-05-05");
        assertThat(fields(perform(get(path()), admin))).containsExactly("year:REQUIRED");
        assertThat(fields(perform(get(path() + "?year=1999"), admin))).containsExactly("year:NOT_ALLOWED_VALUE");
        assertThat(fields(perform(get(path() + "?year=2101"), admin))).containsExactly("year:NOT_ALLOWED_VALUE");
    }

    @Test
    @DisplayName("검사: 같은 날짜 DUPLICATE, 이름 빈칸·41자·보이지 않는 문자, 범위 밖 날짜, 다른 조직은 같은 날짜 가능, 이름 길이는 공백 자른 뒤 코드 포인트 기준")
    void validatesHoliday() throws Exception {
        assertThat(add("2027-03-01", "봄맞이").getStatus()).isEqualTo(201);

        assertThat(fields(add("2027-03-01", "다른 이름"))).containsExactly("day:DUPLICATE");
        assertThat(fields(add("2027-03-02", " "))).containsExactly("name:REQUIRED");
        assertThat(fields(add("2027-03-02", "가".repeat(41)))).containsExactly("name:TOO_LONG");
        assertThat(fields(add("2027-03-02", "쉬는​날"))).containsExactly("name:INVALID_FORMAT");
        assertThat(fields(add("2027-03-02", "쉬는\u2028날"))).containsExactly("name:INVALID_FORMAT");
        assertThat(fields(add("2027-03-02", "쉬는\u2029날"))).containsExactly("name:INVALID_FORMAT");
        assertThat(fields(add("1999-12-31", "옛날"))).containsExactly("day:NOT_ALLOWED_VALUE");
        assertThat(fields(add("2101-01-01", "먼 훗날"))).containsExactly("day:NOT_ALLOWED_VALUE");
        assertThat(add("2027-03-02", "가".repeat(40)).getStatus()).isEqualTo(201);
        assertThat(fields(add("2028-03-02", SUPPLEMENTARY.repeat(41)))).containsExactly("name:TOO_LONG");
        assertThat(add("2028-03-02", SUPPLEMENTARY.repeat(40)).getStatus()).isEqualTo(201);
        assertThat(add("2029-03-02", "  " + "가".repeat(40) + "  ").getStatus()).isEqualTo(201);
        assertThat(perform(post(path()).header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON).content("{\"day\":\"2027-13-01\",\"name\":\"없는 날\"}"),
                admin).getStatus()).isEqualTo(400);
        String otherOrg = json(createOrg(outsider, "다른 조직"), 201).get("orgId").asString();
        assertThat(perform(post("/api/orgs/" + otherOrg + "/holidays")
                .header("Idempotency-Key", UUID.randomUUID().toString()).contentType(MediaType.APPLICATION_JSON)
                .content(body("2027-03-01", "봄맞이")), outsider).getStatus()).isEqualTo(201);
        assertThat(events.stream(HolidaysChanged.class).count()).isEqualTo(5);
    }

    @Test
    @DisplayName("한 해 상한: 설정 값(테스트 3개)을 넘으면 409 LIMIT_EXCEEDED, 다른 해는 따로 셈")
    void limitsHolidaysPerYear() throws Exception {
        add("2027-01-01", "하나");
        add("2027-02-01", "둘");
        add("2027-03-01", "셋");

        assertThat(code(add("2027-04-01", "넷"), 409)).isEqualTo("LIMIT_EXCEEDED");
        assertThat(add("2028-04-01", "다음 해").getStatus()).isEqualTo(201);
    }

    @Test
    @DisplayName("이름 고치기: version 필수·어긋나면 409, 같은 이름이면 기록 없음, 날짜는 그대로, 이벤트 없음, 이름 길이는 코드 포인트 기준")
    void renamesHoliday() throws Exception {
        String id = json(add("2027-06-06", "기념일"), 201).get("holidayId").asString();
        events.clear();

        JsonNode renamed = json(rename(id, 0, " 기억하는 날 "), 200);

        assertThat(renamed.get("name").asString()).isEqualTo("기억하는 날");
        assertThat(renamed.get("day").asString()).isEqualTo("2027-06-06");
        assertThat(renamed.get("version").asInt()).isOne();
        assertThat(code(rename(id, 0, "다시"), 409)).isEqualTo("VERSION_CONFLICT");
        assertThat(json(rename(id, 1, "기억하는 날"), 200).get("version").asInt()).isOne();
        assertThat(fields(rename(id, 1, "가".repeat(41)))).containsExactly("name:TOO_LONG");
        assertThat(perform(patch(path() + "/" + id).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"버전 없음\"}"), admin).getStatus()).isEqualTo(400);
        assertThat(logCount("HOLIDAY_RENAMED")).isOne();
        assertThat(events.stream(HolidaysChanged.class)).isEmpty();
        assertThat(fields(rename(id, 1, SUPPLEMENTARY.repeat(41)))).containsExactly("name:TOO_LONG");
        assertThat(json(rename(id, 1, SUPPLEMENTARY.repeat(40)), 200).get("name").asString())
                .isEqualTo(SUPPLEMENTARY.repeat(40));
    }

    @Test
    @DisplayName("빼기: 204, 활동 기록은 지운 날짜, 변경 이벤트, 다시 빼면 404")
    void removesHoliday() throws Exception {
        String id = json(add("2027-08-15", "여름 쉬는 날"), 201).get("holidayId").asString();
        events.clear();

        assertThat(perform(delete(path() + "/" + id), admin).getStatus()).isEqualTo(204);

        assertThat(jdbc.sql("SELECT COUNT(*) FROM org_holiday WHERE org_id = :org").param("org", orgId)
                .query(Integer.class).single()).isZero();
        assertThat(jdbc.sql("SELECT before_value FROM org_activity_log WHERE org_id = :org AND action = :action")
                .param("org", orgId).param("action", "HOLIDAY_REMOVED").query(String.class).single())
                .isEqualTo("2027-08-15");
        assertThat(events.stream(HolidaysChanged.class).toList())
                .containsExactly(new HolidaysChanged(UUID.fromString(orgId), LocalDate.of(2027, 8, 15)));
        assertThat(code(perform(delete(path() + "/" + id), admin), 404)).isEqualTo("NOT_FOUND");
    }

    @Test
    @DisplayName("격리: 다른 조직의 휴일 ID로 고치기·빼기는 404, 다른 조직 관리자는 목록도 404, 구성원은 403")
    void isolatesHolidays() throws Exception {
        String id = json(add("2027-10-03", "하늘 열린 날"), 201).get("holidayId").asString();
        String otherOrg = json(createOrg(outsider, "다른 조직"), 201).get("orgId").asString();
        String otherPath = "/api/orgs/" + otherOrg + "/holidays/" + id;

        assertThat(perform(patch(otherPath).contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\":0,\"name\":\"가로채기\"}"), outsider).getStatus()).isEqualTo(404);
        assertThat(perform(delete(otherPath), outsider).getStatus()).isEqualTo(404);
        assertThat(perform(get(path() + "?year=2027"), outsider).getStatus()).isEqualTo(404);
        assertThat(perform(get(path() + "?year=2027"), member).getStatus()).isEqualTo(403);
        assertThat(jdbc.sql("SELECT name FROM org_holiday WHERE id = :id").param("id", id).query(String.class)
                .single()).isEqualTo("하늘 열린 날");
    }

    @Test
    @DisplayName("보관된 조직: 목록은 되고 더하기·고치기·빼기는 409 READ_ONLY")
    void archivedOrgIsReadOnly() throws Exception {
        String id = json(add("2027-10-09", "글자의 날"), 201).get("holidayId").asString();
        jdbc.sql("UPDATE organization SET state = 'ARCHIVED' WHERE id = :org").param("org", orgId).update();

        assertThat(perform(get(path() + "?year=2027"), admin).getStatus()).isEqualTo(200);
        assertThat(code(add("2027-10-10", "다음 날"), 409)).isEqualTo("READ_ONLY");
        assertThat(code(rename(id, 0, "바꾸기"), 409)).isEqualTo("READ_ONLY");
        assertThat(code(perform(delete(path() + "/" + id), admin), 409)).isEqualTo("READ_ONLY");
    }

    @Test
    @DisplayName("같은 날짜를 동시에 더해도 하나만 201, 나머지는 400 DUPLICATE")
    void concurrentAddsKeepOneHoliday() throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        List<CompletableFuture<MockHttpServletResponse>> calls = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            calls.add(CompletableFuture.supplyAsync(() -> {
                try {
                    if (!start.await(10, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("시작 신호 시간 초과");
                    }
                    return add("2027-12-31", "한 해 끝");
                }
                catch (Exception failure) {
                    throw new IllegalStateException(failure);
                }
            }));
        }
        start.countDown();

        int created = 0;
        for (CompletableFuture<MockHttpServletResponse> call : calls) {
            MockHttpServletResponse response = call.get(30, TimeUnit.SECONDS);
            if (response.getStatus() == 201) {
                created++;
            }
            else {
                assertThat(fields(response)).containsExactly("day:DUPLICATE");
            }
        }

        assertThat(created).isOne();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM org_holiday WHERE org_id = :org").param("org", orgId)
                .query(Integer.class).single()).isOne();
    }

    private String path() {
        return "/api/orgs/" + orgId + "/holidays";
    }

    private String body(String day, String name) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("day", day);
        body.put("name", name);
        return jsonMapper.writeValueAsString(body);
    }

    private MockHttpServletResponse add(String day, String name) throws Exception {
        return add(day, name, UUID.randomUUID().toString());
    }

    private MockHttpServletResponse add(String day, String name, String key) throws Exception {
        return perform(post(path()).header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON)
                .content(body(day, name)), admin);
    }

    private MockHttpServletResponse rename(String id, int version, String name) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("version", version);
        body.put("name", name);
        return perform(patch(path() + "/" + id).contentType(MediaType.APPLICATION_JSON)
                .content(jsonMapper.writeValueAsString(body)), admin);
    }

    private MockHttpServletResponse createOrg(UUID actor, String name) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("visibility", "PRIVATE");
        body.put("timeZone", "Asia/Seoul");
        body.put("firstTeam", Map.of("name", "첫 팀", "jobTypeKey", "basic"));
        return perform(post("/api/orgs").header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON).content(jsonMapper.writeValueAsString(body)), actor);
    }

    private MockHttpServletResponse perform(MockHttpServletRequestBuilder request, UUID actor) throws Exception {
        return mockMvc.perform(request.with(authentication(new AccountAuthentication(actor, Instant.now())))
                .with(csrfToken())).andReturn().getResponse();
    }

    private void insertOrgMembership(String org, UUID account) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        jdbc.sql("""
                        INSERT INTO org_membership (id, org_id, account_id, kind, org_admin, state, joined_via,
                            expires_at, created_at, updated_at, version, admission_review)
                        VALUES (:id, :org, :account, 'MEMBER', :admin, 'ACTIVE', 'INVITATION', NULL, :now, :now, 0,
                            FALSE)
                        """)
                .param("id", UUID.randomUUID().toString())
                .param("org", org)
                .param("account", account.toString())
                .param("admin", false)
                .param("now", now)
                .update();
    }

    private int logCount(String action) {
        return jdbc.sql("SELECT COUNT(*) FROM org_activity_log WHERE org_id = :org AND action = :action")
                .param("org", orgId).param("action", action).query(Integer.class).single();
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
