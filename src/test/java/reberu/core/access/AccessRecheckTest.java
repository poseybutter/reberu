package reberu.core.access;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static reberu.TestCsrf.csrfToken;

import fakemodule.FakeModules;
import fakemodule.org.FakeOrgModule;
import fakemodule.team.FakeTeamModule;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import reberu.LockWaits;
import reberu.TestcontainersConfiguration;
import reberu.core.access.MembershipDirectory.Role;
import reberu.core.account.Accounts;
import reberu.core.account.GoogleProfile;
import reberu.core.auth.security.AccountAuthentication;
import reberu.core.calendar.service.HolidayService;
import reberu.core.module.service.ModuleService;
import reberu.core.support.ErrorCode;
import reberu.core.support.ReberuException;
import reberu.core.tenancy.service.JobTypeService;
import reberu.core.tenancy.service.OrgSettingsService;
import reberu.core.tenancy.service.TeamFieldService;
import reberu.core.tenancy.service.TeamService;
import reberu.core.tenancy.service.TeamSettingsService;
import reberu.project.service.ProjectService;
import reberu.task.TaskState;
import reberu.task.service.TaskService;
import reberu.todo.service.TodoService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, FakeModules.class})
class AccessRecheckTest {

    private static final List<String> TABLES = List.of("todo", "task_field_value", "task_label_link", "task_item", "task",
            "project_field_value", "project_member", "project", "org_holiday", "team_module_state",
            "org_module_state", "org_activity_log", "team_activity_log", "team_custom_field", "team_task_label",
            "team_membership", "team", "job_type", "org_membership", "organization", "api_idempotency_key",
            "account_consent", "account");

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
    DataSource dataSource;

    @Autowired
    TaskService tasks;

    @Autowired
    ProjectService projects;

    @Autowired
    TeamFieldService teamFields;

    @Autowired
    TeamSettingsService teamSettings;

    @Autowired
    ModuleService modules;

    @Autowired
    HolidayService holidays;

    @Autowired
    JobTypeService jobTypes;

    @Autowired
    OrgSettingsService orgSettings;

    @Autowired
    TeamService teams;

    @Autowired
    TodoService todos;

    private UUID orgAdmin;
    private UUID teamAdmin;
    private UUID member;
    private UUID guest;
    private UUID org;
    private UUID team;
    private UUID project;

    @BeforeEach
    void setUp() throws Exception {
        for (String table : TABLES) {
            jdbc.sql("DELETE FROM " + table).update();
        }
        orgAdmin = newAccount("orgadmin");
        teamAdmin = newAccount("teamadmin");
        member = newAccount("member");
        guest = newAccount("guest");
        org = UUID.fromString(json(createOrg(), 201).get("orgId").asString());
        insertOrgMembership(teamAdmin, "MEMBER");
        insertOrgMembership(member, "MEMBER");
        insertOrgMembership(guest, "GUEST");
        team = createTeam();
        insertTeamMembership(member, "TEAM_MEMBER", null);
        insertTeamMembership(guest, "TEAM_MEMBER", LocalDateTime.now(ZoneOffset.UTC).plusDays(3));
        project = UUID.fromString(json(perform(post("/api/teams/" + team + "/projects")
                .header("Idempotency-Key", UUID.randomUUID().toString()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"별빛 정원\"}"), teamAdmin), 201).get("projectId").asString());
    }

    @Test
    @DisplayName("TEN-CTX-10·T-AUTHZ-RELOCK: 판정 뒤 강등된 팀 관리자가 남의 업무 지우기·프로젝트 보관 403, 업무·프로젝트·활동 기록 그대로")
    void rechecksDemotedTeamAdmin() throws Exception {
        UUID taskId = createTask(member);
        TeamContext judged = new TeamContext(team, org, teamAdmin, Role.TEAM_ADMIN, false, false);
        setTeamRole(teamAdmin, "TEAM_MEMBER");

        assertThat(rejection(() -> tasks.delete(judged, taskId))).isEqualTo(ErrorCode.FORBIDDEN_ACTION);
        assertThat(rejection(() -> tasks.changeState(judged, taskId, TaskState.DONE)))
                .isEqualTo(ErrorCode.FORBIDDEN_ACTION);
        assertThat(rejection(() -> projects.archive(org, team, project, teamAdmin)))
                .isEqualTo(ErrorCode.FORBIDDEN_ACTION);

        assertThat(jdbc.sql("SELECT CONCAT(state, ':', CASE WHEN deleted_at IS NULL THEN 'kept' ELSE 'deleted' END)"
                        + " FROM task WHERE id = :id")
                .param("id", taskId.toString()).query(String.class).single()).isEqualTo("TODO:kept");
        assertThat(jdbc.sql("SELECT state FROM project WHERE id = :id").param("id", project.toString())
                .query(String.class).single()).isEqualTo("ACTIVE");
        assertThat(count("SELECT COUNT(*) FROM team_activity_log WHERE action IN ('TASK_DELETED',"
                + " 'TASK_STATE_CHANGED', 'PROJECT_ARCHIVED')")).isZero();
    }

    @Test
    @DisplayName("TEN-CTX-10·T-AUTHZ-RELOCK: 판정 뒤 읽기 전용으로 강등된 팀 관리자는 팀 데이터를 바꾸는 서비스 14개 모두 잠근 뒤 403")
    void rechecksEveryTeamWrite() {
        TeamContext judged = new TeamContext(team, org, teamAdmin, Role.TEAM_ADMIN, false, false);
        UUID any = UUID.randomUUID();
        setTeamRole(teamAdmin, "VIEWER");

        Map<String, Runnable> writes = new LinkedHashMap<>();
        writes.put("업무 만들기", () -> tasks.create(judged, null));
        writes.put("업무 고치기", () -> tasks.update(judged, any, 0, null));
        writes.put("업무 상태 바꾸기", () -> tasks.changeState(judged, any, TaskState.DONE));
        writes.put("업무 지우기", () -> tasks.delete(judged, any));
        writes.put("프로젝트 만들기", () -> projects.create(org, team, teamAdmin, null));
        writes.put("프로젝트 고치기", () -> projects.update(org, team, any, teamAdmin, 0, null));
        writes.put("프로젝트 보관", () -> projects.archive(org, team, any, teamAdmin));
        writes.put("프로젝트 복원", () -> projects.restore(org, team, any, teamAdmin));
        writes.put("라벨 만들기", () -> teamFields.createLabel(org, team, teamAdmin, null));
        writes.put("라벨 고치기", () -> teamFields.updateLabel(org, team, any, teamAdmin, null));
        writes.put("추가 항목 만들기", () -> teamFields.createField(org, team, teamAdmin, null));
        writes.put("추가 항목 고치기", () -> teamFields.updateField(org, team, any, teamAdmin, null));
        writes.put("팀 설정 고치기", () -> teamSettings.update(org, team, teamAdmin, null));
        writes.put("팀 모듈 켜기", () -> modules.setTeamEnabled(org, team, FakeTeamModule.KEY, true, null, teamAdmin));

        writes.forEach((name, write) -> assertThat(rejection(write)).as(name).isEqualTo(ErrorCode.FORBIDDEN_ACTION));
    }

    @Test
    @DisplayName("TEN-CTX-10·T-AUTHZ-RELOCK: 판정 뒤 조직 관리자 권한을 잃으면 조직 데이터를 바꾸는 서비스 15개 403, 팀원이 아닌 팀은 404")
    void rechecksEveryOrgWrite() {
        UUID any = UUID.randomUUID();
        jdbc.sql("UPDATE org_membership SET org_admin = FALSE WHERE org_id = :org AND account_id = :account")
                .param("org", org.toString()).param("account", orgAdmin.toString()).update();

        Map<String, Runnable> writes = new LinkedHashMap<>();
        writes.put("휴일 추가", () -> holidays.add(org, orgAdmin, null, null));
        writes.put("휴일 이름 바꾸기", () -> holidays.rename(org, any, orgAdmin, 0, null));
        writes.put("휴일 지우기", () -> holidays.remove(org, any, orgAdmin));
        writes.put("모듈 허용", () -> modules.setAllowed(org, FakeTeamModule.KEY, true, orgAdmin));
        writes.put("조직 모듈 켜기", () -> modules.setOrgEnabled(org, FakeOrgModule.KEY, true, orgAdmin));
        writes.put("직무 유형 만들기", () -> jobTypes.create(org, orgAdmin, null));
        writes.put("직무 유형 고치기", () -> jobTypes.update(org, any, orgAdmin, null));
        writes.put("직무 유형 숨기기", () -> jobTypes.hide(org, any, orgAdmin));
        writes.put("직무 유형 보이기", () -> jobTypes.unhide(org, any, orgAdmin));
        writes.put("조직 설정 고치기", () -> orgSettings.update(org, orgAdmin, null));
        writes.put("조직 보관", () -> orgSettings.archive(org, orgAdmin));
        writes.put("조직 복원", () -> orgSettings.restore(org, orgAdmin));
        writes.put("팀 만들기", () -> teams.create(org, orgAdmin, null));
        writes.put("팀 보관", () -> teams.archive(org, team, orgAdmin));
        writes.put("팀 복원", () -> teams.restore(org, team, orgAdmin, null));

        writes.forEach((name, write) -> assertThat(rejection(write)).as(name).isEqualTo(ErrorCode.FORBIDDEN_ACTION));
        assertThat(rejection(() -> projects.archive(org, team, project, orgAdmin))).isEqualTo(ErrorCode.NOT_FOUND);
        assertThat(jdbc.sql("SELECT state FROM organization WHERE id = :id").param("id", org.toString())
                .query(String.class).single()).isEqualTo("ACTIVE");
        assertThat(jdbc.sql("SELECT state FROM team WHERE id = :id").param("id", team.toString())
                .query(String.class).single()).isEqualTo("ACTIVE");
    }

    @Test
    @DisplayName("TEN-CTX-10·T-AUTHZ-RELOCK: 판정 뒤 팀에서 나갔거나 조직에서 정지되었거나 손님 기한이 지나면 자기 업무도 404")
    void rechecksEndedMembership() throws Exception {
        UUID memberTask = createTask(member);
        UUID guestTask = createTask(guest);
        TeamContext judgedMember = new TeamContext(team, org, member, Role.TEAM_MEMBER, false, false);
        TeamContext judgedGuest = new TeamContext(team, org, guest, Role.TEAM_MEMBER, false, true);

        jdbc.sql("UPDATE team_membership SET state = 'LEFT' WHERE team_id = :team AND account_id = :account")
                .param("team", team.toString()).param("account", member.toString()).update();
        assertThat(rejection(() -> tasks.delete(judgedMember, memberTask))).isEqualTo(ErrorCode.NOT_FOUND);

        jdbc.sql("UPDATE team_membership SET state = 'ACTIVE' WHERE team_id = :team AND account_id = :account")
                .param("team", team.toString()).param("account", member.toString()).update();
        jdbc.sql("UPDATE org_membership SET state = 'SUSPENDED' WHERE org_id = :org AND account_id = :account")
                .param("org", org.toString()).param("account", member.toString()).update();
        assertThat(rejection(() -> tasks.changeState(judgedMember, memberTask, TaskState.DONE)))
                .isEqualTo(ErrorCode.NOT_FOUND);

        jdbc.sql("UPDATE team_membership SET expires_at = :past WHERE team_id = :team AND account_id = :account")
                .param("past", LocalDateTime.now(ZoneOffset.UTC).minusMinutes(1))
                .param("team", team.toString()).param("account", guest.toString()).update();
        assertThat(rejection(() -> tasks.delete(judgedGuest, guestTask))).isEqualTo(ErrorCode.NOT_FOUND);

        assertThat(count("SELECT COUNT(*) FROM task WHERE deleted_at IS NULL AND state = 'TODO'")).isEqualTo(2);
    }

    @Test
    @DisplayName("TEN-CTX-10·T-AUTHZ-RELOCK: 강등이 조직·팀 행을 잠근 동안 시작한 업무 지우기·프로젝트 보관은 강등 커밋 뒤 403, 업무·프로젝트·활동 기록 그대로")
    void rechecksDemotionCommittedWhileWaiting() throws Exception {
        UUID taskId = createTask(member);
        TeamContext judged = new TeamContext(team, org, teamAdmin, Role.TEAM_ADMIN, false, false);
        Held demotion = holdLocks(() -> setTeamRole(teamAdmin, "TEAM_MEMBER"));

        CompletableFuture<ErrorCode> delete = startBlocked(() -> rejection(() -> tasks.delete(judged, taskId)), 1,
                "tasks.delete 조직 행 대기");
        CompletableFuture<ErrorCode> archive = startBlocked(
                () -> rejection(() -> projects.archive(org, team, project, teamAdmin)), 2,
                "projects.archive 조직 행 대기");
        assertThat(delete).as("tasks.delete 조직 행 대기").isNotDone();
        demotion.finish();

        assertThat(delete.get(30, TimeUnit.SECONDS)).isEqualTo(ErrorCode.FORBIDDEN_ACTION);
        assertThat(archive.get(30, TimeUnit.SECONDS)).isEqualTo(ErrorCode.FORBIDDEN_ACTION);
        assertThat(jdbc.sql("SELECT CONCAT(state, ':', CASE WHEN deleted_at IS NULL THEN 'kept' ELSE 'deleted' END)"
                        + " FROM task WHERE id = :id")
                .param("id", taskId.toString()).query(String.class).single()).isEqualTo("TODO:kept");
        assertThat(jdbc.sql("SELECT state FROM project WHERE id = :id").param("id", project.toString())
                .query(String.class).single()).isEqualTo("ACTIVE");
        assertThat(count("SELECT COUNT(*) FROM team_activity_log WHERE action IN ('TASK_DELETED',"
                + " 'PROJECT_ARCHIVED')")).isZero();
    }

    @Test
    @DisplayName("TEN-CTX-10·T-AUTHZ-RELOCK: 팀 나가기가 조직·팀 행을 잠근 동안 시작한 자기 업무 지우기는 커밋 뒤 404, 업무·활동 기록 그대로")
    void rechecksLeaveCommittedWhileWaiting() throws Exception {
        UUID taskId = createTask(member);
        TeamContext judged = new TeamContext(team, org, member, Role.TEAM_MEMBER, false, false);
        Held leave = holdLocks(() -> jdbc.sql("UPDATE team_membership SET state = 'LEFT'"
                        + " WHERE team_id = :team AND account_id = :account")
                .param("team", team.toString()).param("account", member.toString()).update());

        CompletableFuture<ErrorCode> delete = startBlocked(() -> rejection(() -> tasks.delete(judged, taskId)), 1,
                "tasks.delete 조직 행 대기");
        leave.finish();

        assertThat(delete.get(30, TimeUnit.SECONDS)).isEqualTo(ErrorCode.NOT_FOUND);
        assertThat(count("SELECT COUNT(*) FROM task WHERE deleted_at IS NULL AND state = 'TODO'")).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM team_activity_log WHERE action = 'TASK_DELETED'")).isZero();
    }

    @Test
    @DisplayName("TEN-CTX-10·T-AUTHZ-RELOCK·RULE-TODO-07:판정 뒤 팀에서 나간 조직 관리자는 할 일 쓰기 6개 모두 403, 조직 관리자가 아닌 팀원은 404, 할 일 그대로")
    void rechecksTodoMembership() throws Exception {
        insertTeamMembership(orgAdmin, "VIEWER", null);
        UUID todoId = todos.create(new TeamContext(team, org, orgAdmin, Role.VIEWER, true, false), null, "아침 산책");
        UUID any = UUID.randomUUID();
        TeamContext judgedAdmin = new TeamContext(team, org, orgAdmin, Role.VIEWER, true, false);
        TeamContext judgedMember = new TeamContext(team, org, member, Role.TEAM_MEMBER, false, false);
        jdbc.sql("UPDATE team_membership SET state = 'LEFT' WHERE team_id = :team AND account_id IN (:accounts)")
                .param("team", team.toString()).param("accounts", List.of(orgAdmin.toString(), member.toString()))
                .update();

        Map<String, Runnable> writes = new LinkedHashMap<>();
        writes.put("할 일 만들기", () -> todos.create(judgedAdmin, null, "다시"));
        writes.put("할 일 고치기", () -> todos.update(judgedAdmin, todoId, 0, "고침"));
        writes.put("할 일 체크", () -> todos.setDone(judgedAdmin, todoId, true));
        writes.put("할 일 가져오기", () -> todos.moveToToday(judgedAdmin, todoId));
        writes.put("할 일 지우기", () -> todos.delete(judgedAdmin, todoId));
        writes.put("할 일 순서 바꾸기", () -> todos.reorder(judgedAdmin, LocalDate.now(), List.of()));
        writes.forEach((name, write) -> assertThat(rejection(write)).as(name).isEqualTo(ErrorCode.FORBIDDEN_ACTION));
        assertThat(rejection(() -> todos.create(judgedMember, null, "나간 뒤"))).isEqualTo(ErrorCode.NOT_FOUND);
        assertThat(rejection(() -> todos.delete(judgedMember, any))).isEqualTo(ErrorCode.NOT_FOUND);

        assertThat(jdbc.sql("SELECT CONCAT(content, ':', version) FROM todo WHERE deleted_at IS NULL AND done = :no")
                .param("no", false).query(String.class).list()).containsExactly("아침 산책:0");
    }

    private Held holdLocks(Runnable change) throws InterruptedException {
        CountDownLatch done = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread holder = new Thread(() -> {
            try {
                new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                    jdbc.sql("SELECT state FROM organization WHERE id = :id FOR UPDATE")
                            .param("id", org.toString()).query(String.class).single();
                    jdbc.sql("SELECT state FROM team WHERE id = :id FOR UPDATE")
                            .param("id", team.toString()).query(String.class).single();
                    change.run();
                    done.countDown();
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
        assertThat(done.await(10, TimeUnit.SECONDS)).as("잠금 쥐기").isTrue();
        return new Held(holder, release, failure);
    }

    private <T> CompletableFuture<T> startBlocked(Supplier<T> task, int waiters, String label)
            throws InterruptedException {
        CompletableFuture<T> future = CompletableFuture.supplyAsync(task, runnable -> new Thread(runnable).start());
        LockWaits.await(dataSource, waiters, future, label);
        return future;
    }

    private record Held(Thread holder, CountDownLatch release, AtomicReference<Throwable> failure) {

        void finish() throws InterruptedException {
            release.countDown();
            holder.join(TimeUnit.SECONDS.toMillis(30));
            assertThat(holder.isAlive()).as("잠금 쥔 트랜잭션 종료").isFalse();
            assertThat(failure.get()).as("잠금 쥔 트랜잭션 커밋").isNull();
        }

    }

    private static ErrorCode rejection(Runnable write) {
        try {
            write.run();
        }
        catch (ReberuException rejected) {
            return rejected.code();
        }
        throw new AssertionError("거부되지 않음");
    }

    private UUID createTask(UUID assignee) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("title", "첫 화면 그리기");
        body.put("projectId", project.toString());
        body.put("assigneeId", assignee.toString());
        body.put("dueDate", "2027-03-10");
        return UUID.fromString(json(perform(post("/api/teams/" + team + "/tasks")
                .header("Idempotency-Key", UUID.randomUUID().toString()).contentType(MediaType.APPLICATION_JSON)
                .content(jsonMapper.writeValueAsString(body)), teamAdmin), 201).get("taskId").asString());
    }

    private void setTeamRole(UUID account, String role) {
        jdbc.sql("UPDATE team_membership SET role = :role WHERE team_id = :team AND account_id = :account")
                .param("role", role).param("team", team.toString()).param("account", account.toString()).update();
    }

    private UUID createTeam() throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "개발 팀");
        body.put("visibility", "PRIVATE");
        body.put("jobTypeId", jdbc.sql("SELECT id FROM job_type WHERE org_id = :org AND name = '개발'")
                .param("org", org.toString()).query(String.class).single());
        body.put("firstAdminAccountId", teamAdmin.toString());
        return UUID.fromString(json(perform(post("/api/orgs/" + org + "/teams")
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON).content(jsonMapper.writeValueAsString(body)), orgAdmin), 201)
                .get("teamId").asString());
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
                .param("id", UUID.randomUUID().toString())
                .param("org", org.toString())
                .param("account", account.toString())
                .param("kind", kind)
                .param("expires", "GUEST".equals(kind) ? now.plusDays(60) : null)
                .param("now", now)
                .update();
    }

    private void insertTeamMembership(UUID account, String role, LocalDateTime expiresAt) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        jdbc.sql("""
                        INSERT INTO team_membership (id, team_id, account_id, role, state, joined_via, expires_at,
                            created_at, updated_at, version)
                        VALUES (:id, :team, :account, :role, 'ACTIVE', 'DIRECT', :expires, :now, :now, 0)
                        """)
                .param("id", UUID.randomUUID().toString())
                .param("team", team.toString())
                .param("account", account.toString())
                .param("role", role)
                .param("expires", expiresAt)
                .param("now", now)
                .update();
    }

    private int count(String sql) {
        return jdbc.sql(sql).query(Integer.class).single();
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
