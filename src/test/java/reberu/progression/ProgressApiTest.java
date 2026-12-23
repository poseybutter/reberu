package reberu.progression;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static reberu.TestCsrf.csrfToken;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import reberu.TestcontainersConfiguration;
import reberu.core.account.Accounts;
import reberu.core.account.GoogleProfile;
import reberu.core.auth.security.AccountAuthentication;
import reberu.progression.service.ExpLedger;
import reberu.progression.service.ExpLedger.Grant;
import reberu.progression.service.ExpLedger.Revoke;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class ProgressApiTest {

    private static final List<String> TABLES = List.of("exp_ledger", "member_progress", "level_reward_unlock",
            "exp_key_state", "attendance", "attendance_offday_visit", "attendance_streak", "team_module_state",
            "org_activity_log", "team_activity_log", "team_membership", "team", "job_type", "org_membership",
            "organization", "api_idempotency_key", "account_consent", "account");

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    private static final String SOURCE = "TEST_PROGRESS";

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    Accounts accounts;

    @Autowired
    JsonMapper jsonMapper;

    @Autowired
    ExpLedger ledger;

    private UUID orgAdmin;
    private UUID member;
    private UUID viewer;
    private UUID guest;
    private UUID outsider;
    private String orgId;
    private String teamId;
    private String otherTeamId;

    @BeforeEach
    void setUp() throws Exception {
        for (String table : TABLES) {
            jdbc.sql("DELETE FROM " + table).update();
        }
        orgAdmin = newAccount("orgadmin");
        member = newAccount("member");
        viewer = newAccount("viewer");
        guest = newAccount("guest");
        outsider = newAccount("outsider");
        orgId = json(createOrg(), 201).get("orgId").asString();
        insertOrgMembership(member, "MEMBER");
        insertOrgMembership(viewer, "MEMBER");
        insertOrgMembership(guest, "GUEST");
        teamId = createTeam("개발 팀", member);
        otherTeamId = createTeam("기획 팀", member);
        insertTeamMembership(viewer, "VIEWER", null);
        insertTeamMembership(guest, "TEAM_MEMBER", LocalDateTime.now(ZoneOffset.UTC).plusDays(3));
        for (UUID account : List.of(member, viewer, guest)) {
            attendedToday(teamId, account);
        }
        attendedToday(otherTeamId, member);
    }

    @Test
    @DisplayName("RULE-LVL-04·06: 지급 뒤 레벨·누적 EXP·다음 레벨까지 진행률, 회수 뒤 레벨은 그대로이고 진행률은 0")
    void showsLevelAndProgressAfterGrantAndRevoke() throws Exception {
        UUID org = UUID.fromString(orgId);
        UUID team = UUID.fromString(teamId);
        ledger.grant(new Grant(org, team, member, SOURCE, SOURCE + ":a", 100, null, null, null));
        ledger.grant(new Grant(org, team, member, SOURCE, SOURCE + ":b", 30, null, null, null));
        LocalDate today = LocalDate.now(SEOUL);

        JsonNode progress = progress(teamId, member);
        assumeSameDay(today);
        assertThat(fieldNames(progress)).containsExactly("level", "totalExp", "levelExp", "nextLevelExp",
                "progressPercent", "season", "seasonExp", "recent");
        assertThat(progress.get("level").asInt()).isEqualTo(2);
        assertThat(progress.get("totalExp").asInt()).isEqualTo(130);
        assertThat(progress.get("levelExp").asLong()).isEqualTo(100);
        assertThat(progress.get("nextLevelExp").asLong()).isEqualTo(250);
        assertThat(progress.get("progressPercent").asInt()).isEqualTo(20);
        assertThat(progress.get("season").asString()).isEqualTo(YearMonth.from(today).toString());
        assertThat(progress.get("seasonExp").asInt()).isEqualTo(130);
        assertThat(progress.get("recent")).hasSize(2);
        JsonNode latest = progress.get("recent").get(0);
        assertThat(fieldNames(latest)).containsExactly("source", "amount", "occurredOn", "occurredAt");
        assertThat(latest.get("source").asString()).isEqualTo(SOURCE);
        assertThat(latest.get("amount").asInt()).isEqualTo(30);
        assertThat(latest.get("occurredOn").asString()).isEqualTo(today.toString());
        assertThat(Instant.parse(latest.get("occurredAt").asString()))
                .isBetween(Instant.now().minus(1, ChronoUnit.MINUTES), Instant.now());

        ledger.revoke(new Revoke(org, team, SOURCE, SOURCE + ":b", null));
        JsonNode exact = progress(teamId, member);
        assertThat(exact.get("totalExp").asInt()).isEqualTo(100);
        assertThat(exact.get("progressPercent").asInt()).isZero();

        ledger.revoke(new Revoke(org, team, SOURCE, SOURCE + ":a", null));
        JsonNode revoked = progress(teamId, member);
        assumeSameDay(today);
        assertThat(revoked.get("level").asInt()).isEqualTo(2);
        assertThat(revoked.get("totalExp").asInt()).isZero();
        assertThat(revoked.get("levelExp").asLong()).isEqualTo(100);
        assertThat(revoked.get("progressPercent").asInt()).isZero();
        assertThat(revoked.get("seasonExp").asInt()).isZero();
        assertThat(amounts(revoked)).containsExactly(-100, -30, 30, 100);
    }

    @Test
    @DisplayName("RULE-LVL-06: 기록이 없으면 레벨 1과 0, 읽기 전용·손님도 자기 진행을 봄, 조회로 진행 행을 만들지 않음")
    void showsLevelOneWithoutRecords() throws Exception {
        for (UUID account : List.of(viewer, guest)) {
            JsonNode progress = progress(teamId, account);
            assertThat(progress.get("level").asInt()).isOne();
            assertThat(progress.get("totalExp").asInt()).isZero();
            assertThat(progress.get("levelExp").asLong()).isZero();
            assertThat(progress.get("nextLevelExp").asLong()).isEqualTo(100);
            assertThat(progress.get("progressPercent").asInt()).isZero();
            assertThat(progress.get("seasonExp").asInt()).isZero();
            assertThat(progress.get("recent")).isEmpty();
        }
        assertThat(jdbc.sql("SELECT COUNT(*) FROM member_progress").query(Integer.class).single()).isZero();
    }

    @Test
    @DisplayName("RULE-LVL-07·RULE-SEA-02: 저장된 시즌이 이번 시즌이면 시즌 EXP, 지난 시즌이면 0이고 누적 EXP·레벨은 그대로")
    void resetsSeasonExpOnlyForPastSeason() throws Exception {
        LocalDate today = LocalDate.now(SEOUL);
        String current = YearMonth.from(today).toString();
        insertProgress(teamId, member, 260, 3, current, 40);

        JsonNode now = progress(teamId, member);
        assumeSameDay(today);
        assertThat(now.get("seasonExp").asInt()).isEqualTo(40);
        assertThat(now.get("season").asString()).isEqualTo(current);

        jdbc.sql("UPDATE member_progress SET season = :season").param("season",
                YearMonth.from(today).minusMonths(1).toString()).update();
        JsonNode past = progress(teamId, member);
        assumeSameDay(today);
        assertThat(past.get("seasonExp").asInt()).isZero();
        assertThat(past.get("season").asString()).isEqualTo(current);
        assertThat(past.get("totalExp").asInt()).isEqualTo(260);
        assertThat(past.get("level").asInt()).isEqualTo(3);
        assertThat(past.get("progressPercent").asInt()).isEqualTo(5);
        assertThat(jdbc.sql("SELECT season_exp FROM member_progress").query(Integer.class).single()).isEqualTo(40);
    }

    @Test
    @DisplayName("RULE-LVL-08: 최근 내역은 늦은 순 20건, 같은 시각이면 id 늦은 순, 회수는 음수")
    void limitsAndOrdersRecent() throws Exception {
        LocalDateTime base = LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.SECONDS).minusHours(1);
        for (int i = 1; i <= 23; i++) {
            insertLedger(teamId, member, "%08d-0000-7000-8000-000000000000".formatted(i), "k" + i, i,
                    base.plusMinutes(i));
        }
        LocalDateTime tie = base.plusMinutes(30);
        insertLedger(teamId, member, "00000098-0000-7000-8000-000000000000", "tie-a", 98, tie);
        insertLedger(teamId, member, "00000099-0000-7000-8000-000000000000", "tie-b", -99, tie);

        List<Integer> amounts = amounts(progress(teamId, member));

        List<Integer> expected = new ArrayList<>(List.of(-99, 98));
        for (int i = 23; expected.size() < 20; i--) {
            expected.add(i);
        }
        assertThat(amounts).containsExactlyElementsOf(expected);
    }

    @Test
    @DisplayName("RULE-COM-01·RULE-LVL-06: 다른 팀과 다른 계정의 EXP는 섞이지 않고, 응답에 계정 ID와 멱등 키가 없음")
    void isolatesTeamsAndAccounts() throws Exception {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.SECONDS);
        insertLedger(teamId, member, UUID.randomUUID().toString(), "mine", 7, now);
        insertLedger(otherTeamId, member, UUID.randomUUID().toString(), "other-team", 500, now);
        insertLedger(teamId, viewer, UUID.randomUUID().toString(), "other-account", 900, now);
        insertProgress(teamId, member, 7, 1, YearMonth.now(SEOUL).toString(), 7);
        insertProgress(otherTeamId, member, 500, 4, YearMonth.now(SEOUL).toString(), 500);
        insertProgress(teamId, viewer, 900, 6, YearMonth.now(SEOUL).toString(), 900);

        MockHttpServletResponse response = perform(get(path(teamId)), member);
        JsonNode mine = json(response, 200);
        assertThat(mine.get("totalExp").asInt()).isEqualTo(7);
        assertThat(amounts(mine)).containsExactly(7);
        String body = response.getContentAsString();
        assertThat(body).doesNotContain(member.toString(), viewer.toString(), teamId, "mine");

        JsonNode other = progress(otherTeamId, member);
        assertThat(other.get("totalExp").asInt()).isEqualTo(500);
        assertThat(amounts(other)).containsExactly(500);
    }

    @Test
    @DisplayName("API-TADM-01: 팀 밖 계정과 없는 팀은 같은 404, 팀 멤버십 없는 조직 관리자는 403, 로그인 없으면 401")
    void rejectsWithoutMembership() throws Exception {
        MockHttpServletResponse hidden = perform(get(path(teamId)), outsider);
        MockHttpServletResponse missing = perform(get(path(UUID.randomUUID().toString())), member);
        assertThat(hidden.getStatus()).isEqualTo(404);
        assertThat(missing.getStatus()).isEqualTo(404);
        assertThat(json(hidden).get("code").asString()).isEqualTo(json(missing).get("code").asString());

        assertThat(json(perform(get(path(teamId)), orgAdmin), 403).get("code").asString())
                .isEqualTo("FORBIDDEN_ACTION");
        assertThat(mockMvc.perform(get(path(teamId))).andReturn().getResponse().getStatus()).isEqualTo(401);
    }

    private JsonNode progress(String team, UUID account) throws Exception {
        return json(perform(get(path(team)), account), 200);
    }

    private static String path(String team) {
        return "/api/teams/" + team + "/progress";
    }

    private static void assumeSameDay(LocalDate before) {
        assumeTrue(before.equals(LocalDate.now(SEOUL)), "요청 사이에 조직 시간대 자정을 넘김");
    }

    private static List<String> fieldNames(JsonNode node) {
        List<String> names = new ArrayList<>();
        node.propertyNames().forEach(names::add);
        return names;
    }

    private static List<Integer> amounts(JsonNode progress) {
        List<Integer> amounts = new ArrayList<>();
        progress.get("recent").forEach(entry -> amounts.add(entry.get("amount").asInt()));
        return amounts;
    }

    private void attendedToday(String team, UUID account) {
        jdbc.sql("""
                        INSERT INTO attendance (id, team_id, account_id, workday, checked_in_at)
                        VALUES (:id, :team, :account, :day, :now)
                        """)
                .param("id", UUID.randomUUID().toString()).param("team", team).param("account", account.toString())
                .param("day", LocalDate.now(SEOUL)).param("now", LocalDateTime.now(ZoneOffset.UTC)).update();
    }

    private void insertLedger(String team, UUID account, String id, String key, int amount, LocalDateTime at) {
        LocalDate day = at.atOffset(ZoneOffset.UTC).atZoneSameInstant(SEOUL).toLocalDate();
        jdbc.sql("""
                        INSERT INTO exp_ledger (id, team_id, account_id, source, idempotency_key, seq, amount, season,
                            occurred_on, occurred_at)
                        VALUES (:id, :team, :account, :source, :key, 1, :amount, :season, :day, :at)
                        """)
                .param("id", id).param("team", team).param("account", account.toString()).param("source", SOURCE)
                .param("key", key).param("amount", amount).param("season", YearMonth.from(day).toString())
                .param("day", day).param("at", at).update();
    }

    private void insertProgress(String team, UUID account, int totalExp, int level, String season, int seasonExp) {
        jdbc.sql("""
                        INSERT INTO member_progress (id, team_id, account_id, total_exp, level, season, season_exp,
                            version, updated_at)
                        VALUES (:id, :team, :account, :total, :level, :season, :seasonExp, 0, :now)
                        """)
                .param("id", UUID.randomUUID().toString()).param("team", team).param("account", account.toString())
                .param("total", totalExp).param("level", level).param("season", season)
                .param("seasonExp", seasonExp).param("now", LocalDateTime.now(ZoneOffset.UTC)).update();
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

    private void insertTeamMembership(UUID account, String role, LocalDateTime expiresAt) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        jdbc.sql("""
                        INSERT INTO team_membership (id, team_id, account_id, role, state, joined_via, expires_at,
                            created_at, updated_at, version)
                        VALUES (:id, :team, :account, :role, 'ACTIVE', 'DIRECT', :expires, :now, :now, 0)
                        """)
                .param("id", UUID.randomUUID().toString()).param("team", teamId).param("account", account.toString())
                .param("role", role).param("expires", expiresAt).param("now", now).update();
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
