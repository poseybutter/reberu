package reberu.core.access;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static reberu.TestCsrf.csrfToken;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.core.Ordered;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import reberu.TestcontainersConfiguration;
import reberu.core.account.Accounts;
import reberu.core.account.GoogleProfile;
import reberu.core.auth.security.AccountAuthentication;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, AuthorizationMatrixTest.ProbeConfiguration.class})
class AuthorizationMatrixTest {

    private static final Path TENANCY_DOC = Path.of("docs/architecture/tenancy.md");
    private static final List<String> STAGES = List.of("v0.1", "v0.2");
    private static final Set<String> NOT_BUILT = Set.of("현재 상태");
    private static final String PROBE = "X-Matrix-Probe";
    private static final String PASSED = "X-Matrix-Passed";
    private static final UUID OPERATOR = UUID.fromString("00000000-0000-7000-8000-00000000a001");
    private static final List<String> ROLES = List.of("운영자", "조직 관리자", "팀 관리자", "팀원", "읽기 전용");
    private static final Pattern VARIABLE = Pattern.compile("\\{([^}]+)}");
    private static final List<String> TABLES = List.of("org_activity_log", "team_activity_log", "team_membership",
            "team", "job_type", "org_membership", "organization", "api_idempotency_key", "account_consent",
            "account");

    private static final String LEAVE = "팀·조직 스스로 나가기";
    private static final List<Probe> LEAVE_ENDPOINTS = List.of(
            probe("POST /api/me/orgs/{leaveOrgId}/leave"), probe("POST /api/me/teams/{leaveTeamId}/leave"));

    private static final Map<String, List<Probe>> ROWS = new LinkedHashMap<>();

    static {
        row("조직 정지·해제",
                "POST /api/operator/orgs/{targetOrgId}/suspend", "POST /api/operator/orgs/{targetOrgId}/unsuspend");
        row("조직 설정(공개 범위, 가입 방법, 손님 규칙, 시간대)",
                "GET /api/orgs/{orgId}/overview", "GET /api/orgs/{orgId}/settings",
                "PATCH /api/orgs/{orgId}/settings");
        row("조직 보관·복원·삭제 요청", "POST /api/orgs/{orgId}/archive", "POST /api/orgs/{orgId}/restore");
        row("직무 유형 관리, 허용 모듈, 휴일 달력",
                "GET /api/orgs/{orgId}/job-types", "POST /api/orgs/{orgId}/job-types",
                "PATCH /api/orgs/{orgId}/job-types/{jobTypeId}", "POST /api/orgs/{orgId}/job-types/{jobTypeId}/hide",
                "POST /api/orgs/{orgId}/job-types/{jobTypeId}/unhide", "GET /api/orgs/{orgId}/modules",
                "GET /api/orgs/{orgId}/modules/{moduleKey}/impact", "PUT /api/orgs/{orgId}/modules/{moduleKey}/allowed",
                "PUT /api/orgs/{orgId}/modules/{moduleKey}/enabled", "GET /api/orgs/{orgId}/holidays",
                "POST /api/orgs/{orgId}/holidays", "PATCH /api/orgs/{orgId}/holidays/{holidayId}",
                "DELETE /api/orgs/{orgId}/holidays/{holidayId}");
        row("팀 만들기·보관·복원", "POST /api/orgs/{orgId}/teams", "POST /api/orgs/{orgId}/teams/{teamId}/archive",
                "POST /api/orgs/{orgId}/teams/{teamId}/restore");
        row("조직 관리자 지정·해제", "POST /api/orgs/{orgId}/members/{accountId}/grant-org-admin",
                "POST /api/orgs/{orgId}/members/{accountId}/revoke-org-admin");
        row("조직 멤버십 승인·거절·정지·내보내기", "GET /api/orgs/{orgId}/join-requests",
                "POST /api/orgs/{orgId}/join-requests/{accountId}/approve",
                "POST /api/orgs/{orgId}/join-requests/{accountId}/reject", "GET /api/orgs/{orgId}/members",
                "POST /api/orgs/{orgId}/members/{accountId}/suspend",
                "POST /api/orgs/{orgId}/members/{accountId}/unsuspend",
                "POST /api/orgs/{orgId}/members/{accountId}/remove");
        row("손님 초대 승인·연장 승인·구성원 전환", "POST /api/orgs/{orgId}/invitations/{invitationId}/approve",
                "POST /api/orgs/{orgId}/invitations/{invitationId}/reject",
                "POST /api/orgs/{orgId}/members/{accountId}/extend-guest",
                "POST /api/orgs/{orgId}/members/{accountId}/convert-to-member");
        row("팀 관리자가 만든 새 구성원 초대 승인·거절", "POST /api/orgs/{orgId}/invitations/{invitationId}/approve",
                "POST /api/orgs/{orgId}/invitations/{invitationId}/reject");
        row("조직 활동 기록 보기", "GET /api/orgs/{orgId}/activity");
        row("조직 정보·팀 목록 보기", "GET /api/orgs/{orgId}", "GET /api/orgs/{orgId}/teams");
        row("이메일 초대(구성원) 만들기", "-GET /api/orgs/{orgId}/invitations", "-POST /api/orgs/{orgId}/invitations",
                "-POST /api/orgs/{orgId}/invitations/{invitationId}/revoke", "GET /api/teams/{teamId}/invitations",
                "POST /api/teams/{teamId}/invitations", "POST /api/teams/{teamId}/invitations/{invitationId}/revoke");
        row("손님 초대 만들기", "-POST /api/orgs/{orgId}/invitations", "POST /api/teams/{teamId}/invitations");
        row("초대 링크 만들기·끄기", "GET /api/teams/{teamId}/invite-links", "POST /api/teams/{teamId}/invite-links",
                "POST /api/teams/{teamId}/invite-links/{linkId}/disable");
        row("팀 가입 요청 승인·거절", "GET /api/teams/{teamId}/join-requests",
                "POST /api/teams/{teamId}/join-requests/{accountId}/approve",
                "POST /api/teams/{teamId}/join-requests/{accountId}/reject");
        row("팀 역할 바꾸기, 팀 멤버십 정지·내보내기", "POST /api/teams/{teamId}/members",
                "PUT /api/teams/{teamId}/members/{accountId}/role",
                "POST /api/teams/{teamId}/members/{accountId}/suspend",
                "POST /api/teams/{teamId}/members/{accountId}/unsuspend",
                "POST /api/teams/{teamId}/members/{accountId}/remove");
        row("팀 설정, 팀 기능(모듈) 켜고 끄기", "GET /api/teams/{teamId}/overview", "GET /api/teams/{teamId}/settings",
                "PATCH /api/teams/{teamId}/settings", "POST /api/teams/{teamId}/labels",
                "PATCH /api/teams/{teamId}/labels/{labelId}", "POST /api/teams/{teamId}/custom-fields",
                "PATCH /api/teams/{teamId}/custom-fields/{fieldId}", "GET /api/teams/{teamId}/modules",
                "GET /api/teams/{teamId}/modules/{moduleKey}/impact",
                "PUT /api/teams/{teamId}/modules/{moduleKey}/enabled");
        row("팀 활동 기록 보기", "GET /api/teams/{teamId}/activity");
        row("팀 데이터 보기", "GET /api/teams/{teamId}", "GET /api/teams/{teamId}/members",
                "GET /api/teams/{teamId}/labels", "GET /api/teams/{teamId}/custom-fields",
                "GET /api/teams/{teamId}/projects", "GET /api/teams/{teamId}/projects/{projectId}",
                "GET /api/teams/{teamId}/tasks", "GET /api/teams/{teamId}/tasks/{taskId}");
        row("업무 만들기", "POST /api/teams/{teamId}/tasks");
        row("업무 고치기·지우기·상태 바꾸기", "PATCH /api/teams/{teamId}/tasks/{taskId}",
                "PUT /api/teams/{teamId}/tasks/{taskId}/state", "DELETE /api/teams/{teamId}/tasks/{taskId}");
        row("프로젝트 만들기·고치기·보관", "POST /api/teams/{teamId}/projects",
                "PATCH /api/teams/{teamId}/projects/{projectId}",
                "POST /api/teams/{teamId}/projects/{projectId}/archive",
                "POST /api/teams/{teamId}/projects/{projectId}/restore");
        row("오늘의 할 일", "GET /api/teams/{teamId}/todos", "GET /api/teams/{teamId}/todos/overdue",
                "POST /api/teams/{teamId}/todos", "PATCH /api/teams/{teamId}/todos/{todoId}",
                "PUT /api/teams/{teamId}/todos/{todoId}/done", "PUT /api/teams/{teamId}/todos/order",
                "POST /api/teams/{teamId}/todos/{todoId}/move-to-today",
                "DELETE /api/teams/{teamId}/todos/{todoId}");
        row("출석", "GET /api/teams/{teamId}/attendance");
        row("EXP·레벨 진행 보기", "GET /api/teams/{teamId}/progress");
        row("공개 팀 가입 요청", "POST /api/orgs/{orgId}/teams/{teamId}/join");
        ROWS.put(LEAVE, LEAVE_ENDPOINTS);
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
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping handlerMapping;

    private final LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
    private final UUID org = UUID.randomUUID();
    private final UUID team = UUID.randomUUID();
    private final Map<String, UUID> actors = new LinkedHashMap<>();

    @BeforeEach
    void setUp() {
        for (String table : TABLES) {
            jdbc.sql("DELETE FROM " + table).update();
        }
        insertOrg();
        insertTeam();
        actors.put("운영자", OPERATOR);
        actors.put("조직 관리자", member("org-admin", true, null));
        actors.put("팀 관리자", member("team-admin", false, "TEAM_ADMIN"));
        actors.put("팀원", member("team-member", false, "TEAM_MEMBER"));
        actors.put("읽기 전용", member("viewer", false, "VIEWER"));
    }

    @Test
    @DisplayName("T-AUTHZ-MATRIX·TEN-PERM-02: tenancy.md §9.2 만든 단계 행의 모든 칸을 역할별로 확인, 허용은 권한 판정 통과·불가는 403(볼 수 없는 대상은 404)")
    void everyCellIsEnforced() throws Exception {
        List<String> failures = new ArrayList<>();
        int checked = 0;
        for (TableRow row : stageRows()) {
            if (row.action().equals(LEAVE)) {
                continue;
            }
            for (Probe probe : ROWS.get(row.action())) {
                for (int i = 0; i < ROLES.size(); i++) {
                    String role = ROLES.get(i);
                    String cell = row.cells().get(i);
                    boolean allowed = cell.equals("○") || (cell.equals("△") && probe.conditionalAllowed());
                    String outcome = outcome(probe, actors.get(role));
                    String expected = allowed ? "통과" : denial(probe, role);
                    checked++;
                    if (!outcome.equals(expected)) {
                        failures.add(row.action() + " / " + role + " / " + probe + ": " + expected + " 기대, "
                                + outcome);
                    }
                }
            }
        }

        assertThat(checked).isGreaterThan(300);
        assertThat(failures).isEmpty();
    }

    @Test
    @DisplayName("T-AUTHZ-MATRIX·TEN-PERM-02: 스스로 나가기는 팀원·읽기 전용만 바로 되고, 마지막 조직·팀 관리자는 409, 다른 관리자가 있으면 됨, 운영자는 404")
    void leavingFollowsTable() throws Exception {
        TableRow row = stageRows().stream().filter(candidate -> candidate.action().equals(LEAVE)).findFirst()
                .orElseThrow();
        assertThat(row.cells()).containsExactly("", "△", "△", "○", "○");

        assertThat(perform(post(leaveOrg()), OPERATOR).getStatus()).isEqualTo(404);
        assertThat(code(perform(post(leaveOrg()), actors.get("조직 관리자")), 409)).isEqualTo("LAST_ADMIN_REQUIRED");
        assertThat(code(perform(post(leaveTeam()), actors.get("팀 관리자")), 409)).isEqualTo("LAST_ADMIN_REQUIRED");
        assertThat(perform(post(leaveTeam()), actors.get("팀원")).getStatus()).isEqualTo(204);
        assertThat(perform(post(leaveOrg()), actors.get("읽기 전용")).getStatus()).isEqualTo(204);

        member("second-org-admin", true, null);
        member("second-team-admin", false, "TEAM_ADMIN");
        assertThat(perform(post(leaveOrg()), actors.get("조직 관리자")).getStatus()).isEqualTo(204);
        assertThat(perform(post(leaveTeam()), actors.get("팀 관리자")).getStatus()).isEqualTo(204);
    }

    @Test
    @DisplayName("TEN-PERM-02: 조직·팀·운영자 경로의 엔드포인트는 모두 §9.2의 행에 속하고, 연결한 행과 엔드포인트는 문서·서버에 있음")
    void everyEndpointBelongsToRow() throws IOException {
        Set<String> served = servedEndpoints();
        Set<String> mapped = new TreeSet<>();
        ROWS.values().forEach(probes -> probes.forEach(probe -> mapped.add(probe.endpoint())));
        Set<String> scoped = new TreeSet<>();
        served.stream().filter(AuthorizationMatrixTest::scoped).forEach(scoped::add);

        Set<String> stageActions = new TreeSet<>();
        stageRows().forEach(row -> stageActions.add(row.action()));
        Set<String> unmapped = new TreeSet<>(scoped);
        unmapped.removeAll(mapped);
        Set<String> unknown = new TreeSet<>(mapped);
        unknown.removeAll(served);

        assertThat(scoped).hasSizeGreaterThan(60);
        assertThat(unmapped).as("§9.2의 어느 행에도 없는 엔드포인트").isEmpty();
        assertThat(unknown).as("서버에 없는 엔드포인트").isEmpty();
        assertThat(ROWS.keySet()).as("§9.2의 만든 단계 행과 테스트가 연결한 행").containsExactlyInAnyOrderElementsOf(stageActions);
    }

    private String outcome(Probe probe, UUID actor) throws Exception {
        MockHttpServletResponse response = perform(request(HttpMethod.valueOf(probe.method()), path(probe.pattern()))
                .header(PROBE, "on")
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"), actor);
        if ("on".equals(response.getHeader(PASSED))) {
            return "통과";
        }
        String body = response.getContentAsString();
        String code = body.isEmpty() ? "" : jsonMapper.readTree(body).path("code").asString();
        return response.getStatus() + " " + code;
    }

    private static String denial(Probe probe, String role) {
        if (role.equals("운영자") || probe.pattern().startsWith("/api/operator/")) {
            return "404 NOT_FOUND";
        }
        return "403 FORBIDDEN_ACTION";
    }

    private String path(String pattern) {
        Matcher matcher = VARIABLE.matcher(pattern);
        StringBuilder path = new StringBuilder();
        while (matcher.find()) {
            String value = switch (matcher.group(1)) {
                case "orgId", "targetOrgId" -> org.toString();
                case "teamId" -> team.toString();
                case "moduleKey" -> "matrix";
                default -> UUID.randomUUID().toString();
            };
            matcher.appendReplacement(path, value);
        }
        matcher.appendTail(path);
        return path.toString();
    }

    private static List<TableRow> stageRows() throws IOException {
        List<TableRow> rows = new ArrayList<>();
        Set<String> skipped = new TreeSet<>();
        boolean inSection = false;
        for (String line : Files.readAllLines(TENANCY_DOC, StandardCharsets.UTF_8)) {
            if (line.startsWith("### ")) {
                inSection = line.startsWith("### 9.2 ");
                continue;
            }
            if (!inSection || !line.startsWith("| ") || line.startsWith("| 행동 ") || line.startsWith("| ID ")) {
                continue;
            }
            String[] cells = line.split("\\|", -1);
            if (cells.length != 10) {
                continue;
            }
            String stage = cells[7].trim();
            String action = cells[1].trim();
            if (NOT_BUILT.contains(action)) {
                skipped.add(action);
                continue;
            }
            if (STAGES.stream().anyMatch(built -> stage.equals(built) || stage.startsWith(built + " "))) {
                List<String> roles = new ArrayList<>();
                for (int i = 2; i <= 6; i++) {
                    roles.add(cells[i].trim());
                }
                rows.add(new TableRow(action, roles));
            }
        }
        assertThat(rows).as("tenancy.md §9.2 만든 단계 행").hasSizeGreaterThan(15);
        assertThat(skipped).as("아직 만들지 않은 행이 §9.2에 있음").containsExactlyInAnyOrderElementsOf(NOT_BUILT);
        return rows;
    }

    private Set<String> servedEndpoints() {
        Set<String> endpoints = new TreeSet<>();
        for (RequestMappingInfo info : handlerMapping.getHandlerMethods().keySet()) {
            for (String pattern : info.getPatternValues()) {
                for (RequestMethod method : info.getMethodsCondition().getMethods()) {
                    endpoints.add(method + " " + pattern);
                }
            }
        }
        return endpoints;
    }

    private static boolean scoped(String endpoint) {
        String pattern = endpoint.substring(endpoint.indexOf(' ') + 1);
        return (pattern.startsWith("/api/orgs/{orgId}") || pattern.startsWith("/api/teams/{teamId}")
                || pattern.startsWith("/api/operator/")) && !pattern.contains("/mod/");
    }

    private static void row(String action, String... endpoints) {
        List<Probe> probes = new ArrayList<>();
        for (String endpoint : endpoints) {
            probes.add(probe(endpoint));
        }
        ROWS.put(action, List.copyOf(probes));
    }

    private static Probe probe(String endpoint) {
        boolean conditionalAllowed = !endpoint.startsWith("-");
        String[] parts = endpoint.substring(conditionalAllowed ? 0 : 1).split(" ");
        return new Probe(parts[0], parts[1], conditionalAllowed);
    }

    private UUID member(String name, boolean orgAdmin, String teamRole) {
        UUID account = accounts.createWithConsent(new GoogleProfile("sub-" + name + "-" + UUID.randomUUID(),
                name + "@example.com", name, null, null), "v1", "v1", Instant.now());
        jdbc.sql("""
                        INSERT INTO org_membership (id, org_id, account_id, kind, org_admin, state, joined_via,
                            expires_at, created_at, updated_at, version, admission_review)
                        VALUES (:id, :org, :account, 'MEMBER', :admin, 'ACTIVE', 'INVITATION', NULL, :now, :now, 0,
                            FALSE)
                        """)
                .param("id", UUID.randomUUID().toString()).param("org", org.toString())
                .param("account", account.toString()).param("admin", orgAdmin).param("now", now).update();
        if (teamRole != null) {
            jdbc.sql("""
                            INSERT INTO team_membership (id, team_id, account_id, role, state, joined_via, expires_at,
                                created_at, updated_at, version)
                            VALUES (:id, :team, :account, :role, 'ACTIVE', 'DIRECT', NULL, :now, :now, 0)
                            """)
                    .param("id", UUID.randomUUID().toString()).param("team", team.toString())
                    .param("account", account.toString()).param("role", teamRole).param("now", now).update();
        }
        return account;
    }

    private void insertOrg() {
        jdbc.sql("""
                        INSERT INTO organization (id, name, visibility, state, time_zone, join_link_enabled,
                            member_admission_review, join_request_mode, guest_approval_required, guest_default_days,
                            guest_max_days, guest_orgspace_allowed, invitation_ttl_days, ownerless, created_at,
                            updated_at, version)
                        VALUES (:id, '파도', 'PUBLIC', 'ACTIVE', 'Asia/Seoul', :yes, :no, 'APPROVAL', :yes, 30, 90,
                            :no, 7, :no, :now, :now, 0)
                        """)
                .param("id", org.toString()).param("no", false).param("yes", true).param("now", now).update();
    }

    private void insertTeam() {
        jdbc.sql("""
                        INSERT INTO team (id, org_id, name, name_key, visibility, join_mode, state,
                            report_week_start, report_notice_titles, created_at, updated_at, version)
                        VALUES (:id, :org, '바다팀', '바다팀', 'PUBLIC', 'APPROVAL', 'ACTIVE', 1, '[]', :now, :now, 0)
                        """)
                .param("id", team.toString()).param("org", org.toString()).param("now", now).update();
    }

    private String leaveOrg() {
        return "/api/me/orgs/" + org + "/leave";
    }

    private String leaveTeam() {
        return "/api/me/teams/" + team + "/leave";
    }

    private MockHttpServletResponse perform(MockHttpServletRequestBuilder request, UUID account) throws Exception {
        return mockMvc.perform(request.with(authentication(new AccountAuthentication(account, Instant.now())))
                .with(csrfToken())).andReturn().getResponse();
    }

    private String code(MockHttpServletResponse response, int status) throws Exception {
        assertThat(response.getStatus()).isEqualTo(status);
        return jsonMapper.readTree(response.getContentAsString()).path("code").asString();
    }

    private record TableRow(String action, List<String> cells) {
    }

    private record Probe(String method, String pattern, boolean conditionalAllowed) {

        String endpoint() {
            return method + " " + pattern;
        }

        @Override
        public String toString() {
            return endpoint();
        }

    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ProbeConfiguration implements WebMvcConfigurer {

        @Override
        public void addInterceptors(InterceptorRegistry registry) {
            registry.addInterceptor(new HandlerInterceptor() {

                @Override
                public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
                    if (request.getHeader(PROBE) == null) {
                        return true;
                    }
                    response.setHeader(PASSED, "on");
                    response.setStatus(HttpServletResponse.SC_NO_CONTENT);
                    return false;
                }

            }).order(Ordered.HIGHEST_PRECEDENCE + 11);
        }

    }

}
