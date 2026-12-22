package reberu.progression.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static reberu.TestCsrf.csrfToken;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import reberu.TestcontainersConfiguration;
import reberu.core.access.MembershipDirectory.Role;
import reberu.core.access.TeamContext;
import reberu.core.account.Accounts;
import reberu.core.account.GoogleProfile;
import reberu.core.auth.security.AccountAuthentication;
import reberu.core.calendar.Workdays;
import reberu.progression.service.ProgressView.Entry;
import reberu.progression.service.ProgressView.Progress;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class ProgressViewTest {

    private static final List<String> TABLES = List.of("exp_ledger", "member_progress", "level_reward_unlock",
            "exp_key_state", "attendance", "attendance_offday_visit", "attendance_streak", "team_module_state",
            "org_activity_log", "team_activity_log", "team_membership", "team", "job_type", "org_membership",
            "organization", "api_idempotency_key", "account_consent", "account");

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
    PlatformTransactionManager transactionManager;

    @Autowired
    ProgressView progressView;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    private UUID member;
    private UUID org;
    private UUID team;

    @BeforeEach
    void setUp() throws Exception {
        for (String table : TABLES) {
            jdbc.sql("DELETE FROM " + table).update();
        }
        member = accounts.createWithConsent(new GoogleProfile("sub-member-" + UUID.randomUUID(),
                "member@example.com", "member", null, null), "v1", "v1", Instant.now());
        org = UUID.fromString(json(createOrg(), 201).get("orgId").asString());
        team = UUID.fromString(createTeam());
    }

    @AfterEach
    void tearDown() {
        executor.shutdownNow();
    }

    @Test
    @DisplayName("RULE-LVL-06: 조회 도중 커밋된 원장 기록은 같은 응답에 없고 다음 조회에 보임")
    void readsProgressAndRecentFromOneSnapshot() {
        ProgressView view = transactional(new ProgressView(jdbc, new CommitDuringToday()));

        Progress during = view.progress(context());

        assertThat(during.totalExp()).isZero();
        assertThat(during.recent()).isEmpty();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM exp_ledger").query(Long.class).single()).isEqualTo(1L);

        Progress after = progressView.progress(context());

        assertThat(after.recent()).extracting(Entry::amount).containsExactly(10);
    }

    private final class CommitDuringToday implements Workdays {

        @Override
        public LocalDate today(UUID orgId) {
            jdbc.sql("SELECT COUNT(*) FROM member_progress").query(Long.class).single();
            try {
                executor.submit(ProgressViewTest.this::insertLedger).get();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
            return LocalDate.now(SEOUL);
        }

        @Override
        public boolean isWorkday(UUID orgId, LocalDate day) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<LocalDate> workdaysBetween(UUID orgId, LocalDate from, LocalDate to) {
            throw new UnsupportedOperationException();
        }

    }

    private ProgressView transactional(ProgressView target) {
        ProxyFactory factory = new ProxyFactory(target);
        factory.setProxyTargetClass(true);
        factory.addAdvice(new TransactionInterceptor(transactionManager, new AnnotationTransactionAttributeSource()));
        return (ProgressView) factory.getProxy();
    }

    private TeamContext context() {
        return new TeamContext(team, org, member, Role.TEAM_ADMIN, false, false);
    }

    private void insertLedger() {
        LocalDate day = LocalDate.now(SEOUL);
        jdbc.sql("""
                        INSERT INTO exp_ledger (id, team_id, account_id, source, idempotency_key, seq, amount, season,
                            occurred_on, occurred_at)
                        VALUES (:id, :team, :account, 'TEST_PROGRESS', :key, 1, 10, :season, :day, :at)
                        """)
                .param("id", UUID.randomUUID().toString()).param("team", team.toString())
                .param("account", member.toString()).param("key", "TEST_PROGRESS:" + UUID.randomUUID())
                .param("season", YearMonth.from(day).toString()).param("day", day)
                .param("at", LocalDateTime.now(ZoneOffset.UTC)).update();
    }

    private String createTeam() throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "개발 팀");
        body.put("visibility", "PRIVATE");
        body.put("jobTypeId", jdbc.sql("SELECT id FROM job_type WHERE org_id = :org AND name = '개발'")
                .param("org", org.toString()).query(String.class).single());
        body.put("firstAdminAccountId", member.toString());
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
        return mockMvc.perform(request.with(authentication(new AccountAuthentication(member, Instant.now())))
                .with(csrfToken())).andReturn().getResponse();
    }

    private JsonNode json(MockHttpServletResponse response, int status) throws Exception {
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
        return jsonMapper.readTree(response.getContentAsString());
    }

}
