package reberu.task;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static reberu.TestCsrf.csrfToken;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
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

@SpringBootTest(properties = "reberu.task.max-items=3")
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@RecordApplicationEvents
class TaskTest {

    private static final List<String> TABLES = List.of("task_field_value", "task_label_link", "task_item", "task",
            "project_field_value", "project_member", "project", "org_activity_log", "team_activity_log",
            "team_custom_field", "team_task_label", "team_membership", "team", "job_type", "org_membership",
            "organization", "api_idempotency_key", "account_consent", "account");

    private static final String SUPPLEMENTARY = Character.toString(0x20000);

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

    private UUID orgAdmin;
    private UUID teamAdmin;
    private UUID member;
    private UUID viewer;
    private UUID guest;
    private UUID otherTeamAdmin;
    private UUID outsider;
    private String orgId;
    private String teamId;
    private String otherTeamId;
    private String projectId;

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
        otherTeamAdmin = newAccount("otheradmin");
        outsider = newAccount("outsider");
        orgId = json(createOrg(orgAdmin, "새벽 서재"), 201).get("orgId").asString();
        insertOrgMembership(teamAdmin, "MEMBER");
        insertOrgMembership(member, "MEMBER");
        insertOrgMembership(viewer, "MEMBER");
        insertOrgMembership(guest, "GUEST");
        insertOrgMembership(otherTeamAdmin, "MEMBER");
        teamId = createTeam("개발 팀", teamAdmin);
        otherTeamId = createTeam("디자인 팀", otherTeamAdmin);
        insertTeamMembership(teamId, member, "TEAM_MEMBER", null, "ACTIVE");
        insertTeamMembership(teamId, viewer, "VIEWER", null, "ACTIVE");
        insertTeamMembership(teamId, guest, "TEAM_MEMBER", LocalDateTime.now(ZoneOffset.UTC).plusDays(3), "ACTIVE");
        projectId = createProject(teamId, "별빛 정원", teamAdmin);
    }

    @Test
    @DisplayName("만들기: 201, 상태 TODO, 제목 공백 정리, 설명은 허용 목록으로 정리, 세부 항목 순서·공수 합계, 활동 기록, 같은 키는 같은 응답")
    void createsTask() throws Exception {
        String label = createLabel(teamId, "디자인", teamAdmin);
        String field = createField("TASK", "환경", "TEXT", false);
        Map<String, Object> body = task(" 첫 화면 그리기 ", member);
        body.put("description", "<p>설명<script>alert(1)</script></p>");
        body.put("priority", "HIGH");
        body.put("startDate", "2027-03-01");
        body.put("dueDate", "2027-03-05");
        body.put("items", List.of(item(" 시안 ", 60, true), item("검토", 30, null)));
        body.put("labelIds", List.of(label));
        body.put("fields", List.of(value(field, " 운영 ")));
        body.put("important", true);
        body.put("inReport", true);
        String key = UUID.randomUUID().toString();

        MockHttpServletResponse first = create(body, key, teamAdmin);
        String id = json(first, 201).get("taskId").asString();
        MockHttpServletResponse again = create(body, key, teamAdmin);

        assertThat(again.getStatus()).isEqualTo(201);
        assertThat(again.getContentAsString()).isEqualTo(first.getContentAsString());
        JsonNode detail = json(perform(get(path() + "/" + id), viewer), 200);
        assertThat(detail.get("title").asString()).isEqualTo("첫 화면 그리기");
        assertThat(detail.get("description").asString()).isEqualTo("<p>설명</p>");
        assertThat(detail.get("projectId").asString()).isEqualTo(projectId);
        assertThat(detail.get("projectName").asString()).isEqualTo("별빛 정원");
        assertThat(detail.get("assigneeId").asString()).isEqualTo(member.toString());
        assertThat(detail.get("assigneeName").asString()).isEqualTo("member");
        assertThat(detail.get("priority").asString()).isEqualTo("HIGH");
        assertThat(detail.get("state").asString()).isEqualTo("TODO");
        assertThat(detail.get("startDate").asString()).isEqualTo("2027-03-01");
        assertThat(detail.get("dueDate").asString()).isEqualTo("2027-03-05");
        assertThat(detail.get("important").asBoolean()).isTrue();
        assertThat(detail.get("inReport").asBoolean()).isTrue();
        assertThat(detail.get("doneAt").isNull()).isTrue();
        assertThat(itemTexts(detail)).containsExactly("시안/60/true", "검토/30/false");
        assertThat(detail.get("effortMinutes").asInt()).isEqualTo(90);
        assertThat(texts(detail.get("labelIds"))).containsExactly(label);
        assertThat(detail.get("fields").get(0).get("fieldId").asString()).isEqualTo(field);
        assertThat(detail.get("fields").get(0).get("value").asString()).isEqualTo("운영");
        assertThat(detail.get("version").asInt()).isZero();
        assertThat(count("SELECT COUNT(*) FROM task")).isOne();
        assertThat(logs("TASK_CREATED")).containsExactly("null");

        String plain = json(create(task("기본값", null)), 201).get("taskId").asString();
        JsonNode defaults = json(perform(get(path() + "/" + plain), member), 200);
        assertThat(defaults.get("priority").asString()).isEqualTo("NORMAL");
        assertThat(defaults.get("startDate").asString()).isEqualTo("2027-03-10");
        assertThat(defaults.get("assigneeId").isNull()).isTrue();
        assertThat(defaults.get("description").isNull()).isTrue();
        assertThat(defaults.get("important").asBoolean()).isFalse();
        assertThat(defaults.get("inReport").asBoolean()).isFalse();
        assertThat(defaults.get("items")).isEmpty();
        assertThat(defaults.get("labelIds")).isEmpty();
        assertThat(defaults.get("effortMinutes").asInt()).isZero();
    }

    @Test
    @DisplayName("RULE-TEST-01: 제목 빈칸·201자·보이지 않는 문자, 정리 뒤 설명 20,001자, 프로젝트·마감일 없음, 시작일 > 마감일, 보관된 프로젝트, 읽기 전용 담당자, 길이는 코드 포인트")
    void validatesTask() throws Exception {
        String archived = createProject(teamId, "지난 정원", teamAdmin);
        assertThat(perform(post("/api/teams/" + teamId + "/projects/" + archived + "/archive"), teamAdmin)
                .getStatus()).isEqualTo(204);

        assertThat(fields(create(task(" ", null)))).containsExactly("title:REQUIRED");
        assertThat(fields(create(task(null, null)))).containsExactly("title:REQUIRED");
        assertThat(fields(create(task("가".repeat(201), null)))).containsExactly("title:TOO_LONG");
        assertThat(fields(create(task("첫​업무", null)))).containsExactly("title:INVALID_FORMAT");
        assertThat(fields(create(task("첫\n업무", null)))).containsExactly("title:INVALID_FORMAT");
        assertThat(fields(create(task("첫\u2028업무", null)))).containsExactly("title:INVALID_FORMAT");
        assertThat(fields(create(task("첫\u2029업무", null)))).containsExactly("title:INVALID_FORMAT");
        assertThat(fields(create(with(task("업무", null), "description", "가".repeat(20_001)))))
                .containsExactly("description:TOO_LONG");
        assertThat(fields(create(with(task("업무", null), "description", "가".repeat(70_000)))))
                .containsExactly("description:TOO_LONG");
        assertThat(fields(create(with(task("업무", null), "projectId", null)))).containsExactly("projectId:REQUIRED");
        assertThat(fields(create(with(task("업무", null), "dueDate", null)))).containsExactly("dueDate:REQUIRED");
        assertThat(fields(create(with(task("업무", null), "startDate", "2027-03-11"))))
                .containsExactly("dueDate:NOT_ALLOWED_VALUE");
        assertThat(fields(create(with(task("업무", null), "projectId", archived))))
                .containsExactly("projectId:NOT_ALLOWED_VALUE");
        assertThat(fields(create(task("업무", viewer)))).containsExactly("assigneeId:NOT_ALLOWED_VALUE");
        assertThat(count("SELECT COUNT(*) FROM task")).isZero();

        assertThat(create(with(task(SUPPLEMENTARY.repeat(200), null), "description", "가".repeat(20_000)))
                .getStatus()).isEqualTo(201);
        String sanitizedAway = json(create(with(task("  " + "가".repeat(200) + "  ", null), "description",
                "<script>alert(1)</script>")), 201).get("taskId").asString();
        assertThat(json(perform(get(path() + "/" + sanitizedAway), member), 200).get("description").isNull())
                .isTrue();
        assertThat(perform(post(path()).contentType(MediaType.APPLICATION_JSON)
                .content(jsonMapper.writeValueAsString(task("키 없음", null))), teamAdmin).getStatus())
                .isEqualTo(400);
        assertThat(fields(perform(post(path()).contentType(MediaType.APPLICATION_JSON)
                .content(jsonMapper.writeValueAsString(with(task("키 없음", null), "description",
                        "가".repeat(70_000)))), teamAdmin))).containsExactly("Idempotency-Key:REQUIRED");
    }

    @Test
    @DisplayName("T-AUTHZ-TASK·SEC-AUTHZ-10·RULE-TEST-01: 다른 팀 프로젝트·없는 프로젝트, 다른 팀 멤버·조직 밖 계정·정지된 팀원을 담당자로 고르면 404")
    void rejectsReferencesOutsideTeam() throws Exception {
        String otherProject = createProject(otherTeamId, "다른 정원", otherTeamAdmin);
        UUID suspended = newAccount("suspended");
        insertOrgMembership(suspended, "MEMBER");
        insertTeamMembership(teamId, suspended, "TEAM_MEMBER", null, "SUSPENDED");

        assertThat(code(create(with(task("업무", null), "projectId", otherProject)), 404)).isEqualTo("NOT_FOUND");
        assertThat(code(create(with(task("업무", null), "projectId", UUID.randomUUID().toString())), 404))
                .isEqualTo("NOT_FOUND");
        assertThat(code(create(task("업무", otherTeamAdmin)), 404)).isEqualTo("NOT_FOUND");
        assertThat(create(task("업무", outsider)).getStatus()).isEqualTo(404);
        assertThat(create(task("업무", suspended)).getStatus()).isEqualTo(404);
        assertThat(count("SELECT COUNT(*) FROM task")).isZero();
    }

    @Test
    @DisplayName("세부 항목: 상한 넘김, 내용 빈칸·501자·줄바꿈, 공수 없음·0·14,401, 빈 줄은 400, 상한·공수 1과 14,400·내용 500자(코드 포인트)는 저장")
    void validatesItems() throws Exception {
        List<Map<String, Object>> four = List.of(item("가", 30, null), item("나", 30, null), item("다", 30, null),
                item("라", 30, null));
        assertThat(fields(create(with(task("업무", null), "items", four)))).containsExactly("items:TOO_LONG");
        assertThat(fields(create(withItems(item(" ", 30, null))))).containsExactly("items:REQUIRED");
        assertThat(fields(create(withItems(item("가".repeat(501), 30, null))))).containsExactly("items:TOO_LONG");
        assertThat(fields(create(withItems(item("첫\n둘", 30, null))))).containsExactly("items:INVALID_FORMAT");
        assertThat(fields(create(withItems(item("공수 없음", null, null))))).containsExactly("items:REQUIRED");
        assertThat(fields(create(withItems(item("공수 0", 0, null))))).containsExactly("items:NOT_ALLOWED_VALUE");
        assertThat(fields(create(withItems(item("공수 초과", 14_401, null)))))
                .containsExactly("items:NOT_ALLOWED_VALUE");
        assertThat(fields(create(with(task("업무", null), "items", Arrays.asList(item("가", 30, null), null)))))
                .containsExactly("items:NOT_ALLOWED_VALUE");
        assertThat(count("SELECT COUNT(*) FROM task")).isZero();

        String id = json(create(withItems(item(SUPPLEMENTARY.repeat(500), 1, false), item("하루", 14_400, true),
                item("끝", 30, null))), 201).get("taskId").asString();
        JsonNode detail = json(perform(get(path() + "/" + id), member), 200);
        assertThat(detail.get("items")).hasSize(3);
        assertThat(detail.get("items").get(0).get("content").asString()).isEqualTo(SUPPLEMENTARY.repeat(500));
        assertThat(detail.get("effortMinutes").asInt()).isEqualTo(14_431);
    }

    @Test
    @DisplayName("추가 항목: 업무 대상의 숨기지 않은 칸만, 필수 칸, 중복, 한 줄 글의 줄바꿈 거부, 메모는 줄바꿈 허용, 값 길이는 코드 포인트")
    void validatesFieldValues() throws Exception {
        String env = createField("TASK", "환경", "TEXT", true);
        String memo = createField("TASK", "메모", "MEMO", false);
        String projectField = createField("PROJECT", "고객사", "TEXT", false);
        String hidden = createField("TASK", "예전 칸", "TEXT", false);
        hideField(hidden);

        assertThat(fields(create(withFields()))).containsExactly("fields:REQUIRED");
        assertThat(fields(create(withFields(value(env, " "))))).containsExactly("fields:REQUIRED");
        assertThat(fields(create(withFields(value(env, "운영"), value(projectField, "하늘")))))
                .containsExactly("fields:NOT_ALLOWED_VALUE");
        assertThat(fields(create(withFields(value(env, "운영"), value(hidden, "옛 값")))))
                .containsExactly("fields:NOT_ALLOWED_VALUE");
        assertThat(fields(create(withFields(value(env, "운영"), value(env, "개발"))))).containsExactly(
                "fields:DUPLICATE");
        assertThat(fields(create(withFields(value(env, "운영\n개발"))))).containsExactly("fields:INVALID_FORMAT");
        assertThat(fields(create(withFields(value(env, "운영"), value(memo, "가".repeat(2001))))))
                .containsExactly("fields:TOO_LONG");
        assertThat(count("SELECT COUNT(*) FROM task")).isZero();

        String id = json(create(withFields(value(env, "운영"), value(memo, " " + SUPPLEMENTARY.repeat(1998)
                + "\r\n끝 "))), 201).get("taskId").asString();
        JsonNode detail = json(perform(get(path() + "/" + id), member), 200);
        assertThat(detail.get("fields")).hasSize(2);
        assertThat(detail.get("fields").get(1).get("value").asString()).isEqualTo(SUPPLEMENTARY.repeat(1998) + "\n끝");
    }

    @Test
    @DisplayName("라벨: 그 팀 라벨만, 겹치면 하나, 라벨 순서로 보임, 숨긴 라벨은 이미 붙은 것만 유지·새로 붙이면 400, 다른 팀·없는 라벨 400")
    void appliesLabels() throws Exception {
        String first = createLabel(teamId, "첫 라벨", teamAdmin);
        String second = createLabel(teamId, "둘째 라벨", teamAdmin);
        String hidden = createLabel(teamId, "숨긴 라벨", teamAdmin);
        hideLabel(hidden);
        String other = createLabel(otherTeamId, "다른 팀 라벨", otherTeamAdmin);

        String id = json(create(with(task("업무", null), "labelIds", List.of(second, first, first))), 201)
                .get("taskId").asString();
        assertThat(texts(json(perform(get(path() + "/" + id), member), 200).get("labelIds")))
                .containsExactly(first, second);
        assertThat(fields(create(with(task("업무", null), "labelIds", List.of(hidden)))))
                .containsExactly("labelIds:NOT_ALLOWED_VALUE");
        assertThat(fields(create(with(task("업무", null), "labelIds", List.of(other)))))
                .containsExactly("labelIds:NOT_ALLOWED_VALUE");
        assertThat(fields(create(with(task("업무", null), "labelIds", List.of(UUID.randomUUID().toString())))))
                .containsExactly("labelIds:NOT_ALLOWED_VALUE");

        hideLabel(first);
        Map<String, Object> keep = with(task("업무", null), "labelIds", List.of(first));
        JsonNode kept = json(update(id, 0, keep, teamAdmin), 200);
        assertThat(texts(kept.get("labelIds"))).containsExactly(first);
        assertThat(logs("TASK_CHANGED")).containsExactly("labelIds");
        assertThat(json(update(id, 1, with(task("업무", null), "labelIds", List.of())), 200).get("labelIds"))
                .isEmpty();
        assertThat(fields(update(id, 2, keep, teamAdmin))).containsExactly("labelIds:NOT_ALLOWED_VALUE");
    }

    @Test
    @DisplayName("RULE-TEST-04: 통째로 고치기, 바뀐 세부 항목은 옛 줄 소프트 삭제, 버전 어긋나면 409, 바뀐 것 없으면 버전·기록 그대로, 숨긴 칸 값 유지, 보관된 프로젝트는 그대로만")
    void updatesTask() throws Exception {
        String field = createField("TASK", "환경", "TEXT", false);
        String old = createField("TASK", "예전 칸", "TEXT", false);
        String label = createLabel(teamId, "디자인", teamAdmin);
        String nextProject = createProject(teamId, "달빛 정원", teamAdmin);
        Map<String, Object> original = task("첫 업무", member);
        original.put("description", "<p>설명</p>");
        original.put("startDate", "2027-03-01");
        original.put("items", List.of(item("시안", 60, false), item("검토", 30, false)));
        original.put("labelIds", List.of(label));
        original.put("fields", List.of(value(field, "운영"), value(old, "옛 값")));
        original.put("important", true);
        String id = json(create(original), 201).get("taskId").asString();
        hideField(old);

        Map<String, Object> replaced = task(" 바뀐 업무 ", teamAdmin);
        replaced.put("projectId", nextProject);
        replaced.put("priority", "LOW");
        replaced.put("startDate", "2027-03-02");
        replaced.put("dueDate", "2027-03-12");
        replaced.put("items", List.of(item("시안", 60, true)));
        replaced.put("inReport", true);
        JsonNode changed = json(update(id, 0, replaced, teamAdmin), 200);

        assertThat(changed.get("title").asString()).isEqualTo("바뀐 업무");
        assertThat(changed.get("description").isNull()).isTrue();
        assertThat(changed.get("projectName").asString()).isEqualTo("달빛 정원");
        assertThat(changed.get("assigneeId").asString()).isEqualTo(teamAdmin.toString());
        assertThat(changed.get("priority").asString()).isEqualTo("LOW");
        assertThat(changed.get("important").asBoolean()).isFalse();
        assertThat(changed.get("inReport").asBoolean()).isTrue();
        assertThat(itemTexts(changed)).containsExactly("시안/60/true");
        assertThat(changed.get("labelIds")).isEmpty();
        assertThat(changed.get("fields")).isEmpty();
        assertThat(changed.get("version").asInt()).isOne();
        assertThat(logs("TASK_CHANGED")).containsExactly("title;description;projectId;assigneeId;priority;"
                + "startDate=2027-03-02;dueDate=2027-03-12;important;inReport;items;labelIds;fields");
        assertThat(count("SELECT COUNT(*) FROM task_item WHERE deleted_at IS NOT NULL")).isEqualTo(2);
        assertThat(jdbc.sql("SELECT content FROM task_field_value WHERE field_id = :field").param("field", old)
                .query(String.class).single()).isEqualTo("옛 값");

        assertThat(code(update(id, 0, replaced, teamAdmin), 409)).isEqualTo("VERSION_CONFLICT");
        assertThat(json(update(id, 1, replaced, teamAdmin), 200).get("version").asInt()).isOne();
        assertThat(logs("TASK_CHANGED")).hasSize(1);
        assertThat(count("SELECT COUNT(*) FROM task_item")).isEqualTo(3);

        assertThat(fields(update(id, 1, with(replaced, "title", "가".repeat(201)), teamAdmin)))
                .containsExactly("title:TOO_LONG");
        assertThat(fields(update(id, 1, with(replaced, "description", "가".repeat(20_001)), teamAdmin)))
                .containsExactly("description:TOO_LONG");
        assertThat(perform(patch(path() + "/" + id).contentType(MediaType.APPLICATION_JSON)
                .content(jsonMapper.writeValueAsString(replaced)), teamAdmin).getStatus()).isEqualTo(400);

        assertThat(perform(post("/api/teams/" + teamId + "/projects/" + nextProject + "/archive"), teamAdmin)
                .getStatus()).isEqualTo(204);
        JsonNode stillArchived = json(update(id, 1, with(replaced, "title", "보관 뒤"), teamAdmin), 200);
        assertThat(stillArchived.get("projectId").asString()).isEqualTo(nextProject);
        String movedIn = json(create(task("다른 업무", null)), 201).get("taskId").asString();
        assertThat(fields(update(movedIn, 0, with(task("다른 업무", null), "projectId", nextProject), teamAdmin)))
                .containsExactly("projectId:NOT_ALLOWED_VALUE");
    }

    @Test
    @DisplayName("T-AUTHZ-TASK·TEN-PERM: 팀원은 담당자를 자기로만 만들고 자기가 담당자인 업무만 고치기·상태 바꾸기·지우기, 담당자 넘기기 403, 관리자가 맡긴 업무는 됨, 읽기 전용 403, 조직 관리자는 모두")
    void enforcesMemberPermissions() throws Exception {
        assertThat(code(create(task("담당자 없음", null), UUID.randomUUID().toString(), member), 403))
                .isEqualTo("FORBIDDEN_ACTION");
        assertThat(code(create(task("남에게", teamAdmin), UUID.randomUUID().toString(), member), 403))
                .isEqualTo("FORBIDDEN_ACTION");
        String own = json(create(task("내 업무", member), UUID.randomUUID().toString(), member), 201)
                .get("taskId").asString();
        assertThat(create(task("손님 업무", guest), UUID.randomUUID().toString(), guest).getStatus()).isEqualTo(201);
        assertThat(code(create(task("읽기 전용", viewer), UUID.randomUUID().toString(), viewer), 403))
                .isEqualTo("FORBIDDEN_ACTION");

        String assigned = json(create(task("맡긴 업무", member)), 201).get("taskId").asString();
        String adminsTask = json(create(task("관리자 업무", teamAdmin)), 201).get("taskId").asString();
        String unassigned = json(create(task("담당자 없는 업무", null)), 201).get("taskId").asString();

        assertThat(update(assigned, 0, task("맡긴 업무 고침", member), member).getStatus()).isEqualTo(200);
        assertThat(state(assigned, "IN_PROGRESS", member).getStatus()).isEqualTo(200);
        assertThat(code(update(assigned, 2, task("넘기기", teamAdmin), member), 403)).isEqualTo("FORBIDDEN_ACTION");
        assertThat(code(update(own, 0, task("비우기", null), member), 403)).isEqualTo("FORBIDDEN_ACTION");
        for (String other : List.of(adminsTask, unassigned)) {
            assertThat(code(update(other, 0, task("가로채기", member), member), 403)).isEqualTo("FORBIDDEN_ACTION");
            assertThat(code(state(other, "DONE", member), 403)).isEqualTo("FORBIDDEN_ACTION");
            assertThat(code(perform(delete(path() + "/" + other), member), 403)).isEqualTo("FORBIDDEN_ACTION");
        }
        assertThat(code(state(assigned, "DONE", viewer), 403)).isEqualTo("FORBIDDEN_ACTION");
        assertThat(perform(delete(path() + "/" + assigned), member).getStatus()).isEqualTo(204);

        assertThat(create(task("조직 관리자 업무", null), UUID.randomUUID().toString(), orgAdmin).getStatus())
                .isEqualTo(201);
        assertThat(update(adminsTask, 0, task("조직 관리자가 고침", member), orgAdmin).getStatus()).isEqualTo(200);
        assertThat(update(unassigned, 0, task("팀 관리자가 맡김", guest), teamAdmin).getStatus()).isEqualTo(200);
        assertThat(state(unassigned, "DONE", guest).getStatus()).isEqualTo(200);
        assertThat(count("SELECT COUNT(*) FROM task WHERE title IN ('넘기기', '비우기', '가로채기')")).isZero();
    }

    @Test
    @DisplayName("상태: 같은 상태는 무변경 성공, DONE이면 doneAt·TaskCompleted, 나오면 비우고 TaskReopened, DONE 담당자 변경 400, DONE 업무 지우면 TaskDeleted, 활동 기록 전·후 값")
    void changesStateAndPublishesEvents() throws Exception {
        UUID org = UUID.fromString(orgId);
        UUID team = UUID.fromString(teamId);
        String id = json(create(urgent("업무", member)), 201).get("taskId").asString();
        UUID taskId = UUID.fromString(id);

        JsonNode progress = json(state(id, "IN_PROGRESS", member), 200);
        assertThat(progress.get("state").asString()).isEqualTo("IN_PROGRESS");
        assertThat(json(state(id, "IN_PROGRESS", member), 200).get("version").asInt()).isOne();
        assertThat(stateLogs()).containsExactly("TODO>IN_PROGRESS");
        assertThat(events.stream(TaskCompleted.class)).isEmpty();

        JsonNode done = json(state(id, "DONE", member), 200);
        assertThat(done.get("doneAt").isNull()).isFalse();
        assertThat(events.stream(TaskCompleted.class).toList())
                .containsExactly(new TaskCompleted(org, team, taskId, member, TaskPriority.URGENT, 2));
        assertThat(fields(update(id, 2, urgent("업무", teamAdmin), teamAdmin)))
                .containsExactly("assigneeId:NOT_ALLOWED_VALUE");
        assertThat(update(id, 2, urgent("완료 뒤 제목", member), member).getStatus()).isEqualTo(200);

        JsonNode reopened = json(state(id, "ON_HOLD", member), 200);
        assertThat(reopened.get("doneAt").isNull()).isTrue();
        assertThat(events.stream(TaskReopened.class).toList()).containsExactly(new TaskReopened(org, team, taskId, 4));
        assertThat(update(id, 4, urgent("업무", teamAdmin), teamAdmin).getStatus()).isEqualTo(200);

        assertThat(state(id, "DONE", teamAdmin).getStatus()).isEqualTo(200);
        assertThat(perform(delete(path() + "/" + id), teamAdmin).getStatus()).isEqualTo(204);
        assertThat(events.stream(TaskDeleted.class).toList()).containsExactly(new TaskDeleted(org, team, taskId, 7));
        assertThat(events.stream(TaskCompleted.class).toList()).hasSize(2)
                .last().isEqualTo(new TaskCompleted(org, team, taskId, teamAdmin, TaskPriority.URGENT, 6));
        assertThat(stateLogs()).containsExactly("TODO>IN_PROGRESS", "IN_PROGRESS>DONE", "DONE>ON_HOLD",
                "ON_HOLD>DONE");

        String open = json(create(task("열린 업무", null)), 201).get("taskId").asString();
        assertThat(perform(delete(path() + "/" + open), teamAdmin).getStatus()).isEqualTo(204);
        assertThat(events.stream(TaskDeleted.class)).hasSize(1);
        assertThat(state(open, "DONE", teamAdmin).getStatus()).isEqualTo(404);
        String another = json(create(task("또 다른 업무", null)), 201).get("taskId").asString();
        assertThat(perform(put(path() + "/" + another + "/state").contentType(MediaType.APPLICATION_JSON)
                .content("{}"), teamAdmin).getStatus()).isEqualTo(400);
        assertThat(state(another, "FINISHED", teamAdmin).getStatus()).isEqualTo(400);
    }

    @Test
    @DisplayName("RULE-TEST-02: 네 상태의 모든 조합 전이, DONE으로 들어갈 때만 TaskCompleted, 나올 때만 TaskReopened")
    void movesBetweenAllStates() throws Exception {
        List<String> states = List.of("TODO", "IN_PROGRESS", "ON_HOLD", "DONE");
        for (String from : states) {
            for (String to : states) {
                String id = json(create(task(from + ">" + to, member)), 201).get("taskId").asString();
                if (!from.equals("TODO")) {
                    assertThat(state(id, from, member).getStatus()).isEqualTo(200);
                }
                long completed = events.stream(TaskCompleted.class).count();
                long reopened = events.stream(TaskReopened.class).count();

                JsonNode moved = json(state(id, to, member), 200);

                assertThat(moved.get("state").asString()).as(from + ">" + to).isEqualTo(to);
                assertThat(moved.get("doneAt").isNull()).as(from + ">" + to).isEqualTo(!to.equals("DONE"));
                assertThat(events.stream(TaskCompleted.class).count() - completed).as(from + ">" + to)
                        .isEqualTo(!from.equals("DONE") && to.equals("DONE") ? 1 : 0);
                assertThat(events.stream(TaskReopened.class).count() - reopened).as(from + ">" + to)
                        .isEqualTo(from.equals("DONE") && !to.equals("DONE") ? 1 : 0);
            }
        }
    }

    @Test
    @DisplayName("지우기: 204, 상세·고치기·다시 지우기 404, 목록과 프로젝트 업무 수에서 빠짐, 활동 기록")
    void deletesTask() throws Exception {
        String id = json(create(task("지울 업무", null)), 201).get("taskId").asString();
        create(task("남길 업무", null));

        assertThat(perform(delete(path() + "/" + id), teamAdmin).getStatus()).isEqualTo(204);

        assertThat(perform(get(path() + "/" + id), member).getStatus()).isEqualTo(404);
        assertThat(update(id, 1, task("되살리기", null), teamAdmin).getStatus()).isEqualTo(404);
        assertThat(perform(delete(path() + "/" + id), teamAdmin).getStatus()).isEqualTo(404);
        assertThat(titles(json(perform(get(path()), member), 200))).containsExactly("남길 업무");
        assertThat(json(perform(get("/api/teams/" + teamId + "/projects"), member), 200).get("items").get(0)
                .get("taskCount").asInt()).isOne();
        assertThat(logs("TASK_DELETED")).hasSize(1);
        assertThat(count("SELECT COUNT(*) FROM task WHERE deleted_at IS NOT NULL")).isOne();
    }

    @Test
    @DisplayName("격리: 다른 팀 경로로는 상세·고치기·상태·지우기 404, 팀 밖 사용자 404, 보관된 팀은 쓰기 409 READ_ONLY·읽기는 됨")
    void isolatesTasks() throws Exception {
        String id = json(create(task("업무", null)), 201).get("taskId").asString();
        String otherPath = "/api/teams/" + otherTeamId + "/tasks/" + id;

        assertThat(perform(get(otherPath), otherTeamAdmin).getStatus()).isEqualTo(404);
        assertThat(perform(patch(otherPath).contentType(MediaType.APPLICATION_JSON)
                .content(jsonMapper.writeValueAsString(versioned(0, task("가로채기", null)))), otherTeamAdmin)
                .getStatus()).isEqualTo(404);
        assertThat(perform(put(otherPath + "/state").contentType(MediaType.APPLICATION_JSON)
                .content("{\"state\":\"DONE\"}"), otherTeamAdmin).getStatus()).isEqualTo(404);
        assertThat(perform(delete(otherPath), otherTeamAdmin).getStatus()).isEqualTo(404);
        assertThat(perform(get(path() + "/" + id), outsider).getStatus()).isEqualTo(404);
        assertThat(perform(get(path() + "/" + UUID.randomUUID()), member).getStatus()).isEqualTo(404);

        jdbc.sql("UPDATE team SET state = 'ARCHIVED' WHERE id = :team").param("team", teamId).update();
        assertThat(perform(get(path()), member).getStatus()).isEqualTo(200);
        assertThat(code(create(task("보관 뒤", null)), 409)).isEqualTo("READ_ONLY");
        assertThat(code(state(id, "DONE", teamAdmin), 409)).isEqualTo("READ_ONLY");
        assertThat(jdbc.sql("SELECT state FROM task WHERE id = :id").param("id", id).query(String.class).single())
                .isEqualTo("TODO");
    }

    @Test
    @DisplayName("목록: 최신부터 커서 페이지, 상태·담당자·프로젝트·우선순위·내 업무·마감 범위 거르기, 프로젝트·담당자 이름, 세부 진행과 공수 합계, 프로젝트 목록의 업무 수")
    void listsTasks() throws Exception {
        String second = createProject(teamId, "달빛 정원", teamAdmin);
        create(withItems(item("시안", 60, true), item("검토", 30, false)));
        String doing = json(create(with(task("진행 업무", member), "priority", "HIGH")), 201).get("taskId")
                .asString();
        state(doing, "IN_PROGRESS", teamAdmin);
        create(with(with(task("다른 프로젝트 업무", teamAdmin), "projectId", second), "dueDate", "2027-03-20"));

        JsonNode first = json(perform(get(path() + "?limit=2"), viewer), 200);
        assertThat(titles(first)).containsExactly("다른 프로젝트 업무", "진행 업무");
        JsonNode rest = json(perform(get(path() + "?limit=2&cursor=" + first.get("nextCursor").asString()), viewer),
                200);
        assertThat(titles(rest)).containsExactly("업무");
        assertThat(rest.get("nextCursor").isNull()).isTrue();
        JsonNode withItems = rest.get("items").get(0);
        assertThat(withItems.get("projectName").asString()).isEqualTo("별빛 정원");
        assertThat(withItems.get("itemsDone").asInt()).isOne();
        assertThat(withItems.get("itemsTotal").asInt()).isEqualTo(2);
        assertThat(withItems.get("effortMinutes").asInt()).isEqualTo(90);
        assertThat(withItems.get("assigneeId").isNull()).isTrue();
        assertThat(first.get("items").get(1).get("assigneeName").asString()).isEqualTo("member");
        assertThat(first.get("items").get(1).get("state").asString()).isEqualTo("IN_PROGRESS");

        assertThat(titles(json(perform(get(path() + "?state=IN_PROGRESS"), member), 200)))
                .containsExactly("진행 업무");
        assertThat(titles(json(perform(get(path() + "?assigneeId=" + teamAdmin), member), 200)))
                .containsExactly("다른 프로젝트 업무");
        assertThat(titles(json(perform(get(path() + "?projectId=" + projectId), member), 200)))
                .containsExactly("진행 업무", "업무");
        assertThat(titles(json(perform(get(path() + "?priority=NORMAL"), member), 200)))
                .containsExactly("다른 프로젝트 업무", "업무");
        assertThat(titles(json(perform(get(path() + "?mine=true"), member), 200))).containsExactly("진행 업무");
        assertThat(perform(get(path() + "?state=DONE&limit=2&cursor=" + first.get("nextCursor").asString()), member)
                .getStatus()).isEqualTo(400);
        assertThat(perform(get(path() + "?state=FINISHED"), member).getStatus()).isEqualTo(400);
        assertThat(titles(json(perform(get(path() + "?dueFrom=2027-03-11"), member), 200)))
                .containsExactly("다른 프로젝트 업무");
        assertThat(titles(json(perform(get(path() + "?dueTo=2027-03-10"), member), 200)))
                .containsExactly("진행 업무", "업무");
        assertThat(titles(json(perform(get(path() + "?dueFrom=2027-03-10&dueTo=2027-03-20"), member), 200)))
                .containsExactly("다른 프로젝트 업무", "진행 업무", "업무");
        assertThat(fields(perform(get(path() + "?dueFrom=2027-03-11&dueTo=2027-03-10"), member)))
                .containsExactly("dueTo:NOT_ALLOWED_VALUE");
        assertThat(perform(get(path() + "?dueFrom=2027-13-01"), member).getStatus()).isEqualTo(400);
        assertThat(perform(get(path() + "?dueFrom=2027-03-01&limit=2&cursor=" + first.get("nextCursor").asString()),
                member).getStatus()).isEqualTo(400);

        JsonNode projectList = json(perform(get("/api/teams/" + teamId + "/projects"), member), 200);
        Map<String, Integer> taskCounts = new LinkedHashMap<>();
        projectList.get("items").forEach(project -> taskCounts.put(project.get("name").asString(),
                project.get("taskCount").asInt()));
        assertThat(taskCounts).containsExactly(Map.entry("달빛 정원", 1), Map.entry("별빛 정원", 2));
    }

    @Test
    @DisplayName("RULE-COM-05: 2000~2100년 밖의 시작일·마감일·마감 거르기는 400, 경계 날짜는 저장과 조회")
    void rejectsUnsupportedDates() throws Exception {
        for (String day : List.of("1999-12-31", "2101-01-01", "+999999999-01-01")) {
            assertThat(fields(create(with(task("업무", null), "dueDate", day))))
                    .containsExactly("dueDate:NOT_ALLOWED_VALUE");
            assertThat(fields(create(with(task("업무", null), "startDate", day))))
                    .containsExactly("startDate:NOT_ALLOWED_VALUE");
            assertThat(fields(perform(get(path()).param("dueFrom", day), member)))
                    .containsExactly("dueFrom:NOT_ALLOWED_VALUE");
            assertThat(fields(perform(get(path()).param("dueTo", day), member)))
                    .containsExactly("dueTo:NOT_ALLOWED_VALUE");
        }
        String id = json(create(with(with(task("경계", null), "startDate", "2000-01-01"), "dueDate",
                "2100-12-31")), 201).get("taskId").asString();
        assertThat(fields(update(id, 0, with(task("경계", null), "dueDate", "+999999999-01-01"))))
                .containsExactly("dueDate:NOT_ALLOWED_VALUE");
        assertThat(json(perform(get(path()).param("dueFrom", "2000-01-01").param("dueTo", "2100-12-31"), member),
                200).get("items")).hasSize(1);
    }

    private String path() {
        return "/api/teams/" + teamId + "/tasks";
    }

    private Map<String, Object> task(String title, UUID assigneeId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("title", title);
        body.put("projectId", projectId);
        body.put("assigneeId", assigneeId == null ? null : assigneeId.toString());
        body.put("dueDate", "2027-03-10");
        return body;
    }

    private Map<String, Object> urgent(String title, UUID assigneeId) {
        return with(task(title, assigneeId), "priority", "URGENT");
    }

    private static Map<String, Object> with(Map<String, Object> body, String key, Object value) {
        Map<String, Object> copy = new LinkedHashMap<>(body);
        copy.put(key, value);
        return copy;
    }

    @SafeVarargs
    private Map<String, Object> withItems(Map<String, Object>... items) {
        return with(task("업무", null), "items", List.of(items));
    }

    @SafeVarargs
    private Map<String, Object> withFields(Map<String, String>... values) {
        return with(task("업무", null), "fields", List.of(values));
    }

    private static Map<String, Object> item(String content, Integer effortMinutes, Boolean done) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("content", content);
        item.put("effortMinutes", effortMinutes);
        item.put("done", done);
        return item;
    }

    private static Map<String, String> value(String fieldId, String value) {
        return Map.of("fieldId", fieldId, "value", value);
    }

    private static Map<String, Object> versioned(int version, Map<String, Object> body) {
        Map<String, Object> withVersion = new LinkedHashMap<>();
        withVersion.put("version", version);
        withVersion.putAll(body);
        return withVersion;
    }

    private MockHttpServletResponse create(Map<String, Object> body) throws Exception {
        return create(body, UUID.randomUUID().toString(), teamAdmin);
    }

    private MockHttpServletResponse create(Map<String, Object> body, String key, UUID actor) throws Exception {
        return perform(post(path()).header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON)
                .content(jsonMapper.writeValueAsString(body)), actor);
    }

    private MockHttpServletResponse update(String id, int version, Map<String, Object> body) throws Exception {
        return update(id, version, body, teamAdmin);
    }

    private MockHttpServletResponse update(String id, int version, Map<String, Object> body, UUID actor)
            throws Exception {
        return perform(patch(path() + "/" + id).contentType(MediaType.APPLICATION_JSON)
                .content(jsonMapper.writeValueAsString(versioned(version, body))), actor);
    }

    private MockHttpServletResponse state(String id, String state, UUID actor) throws Exception {
        return perform(put(path() + "/" + id + "/state").contentType(MediaType.APPLICATION_JSON)
                .content(jsonMapper.writeValueAsString(Map.of("state", state))), actor);
    }

    private String createProject(String team, String name, UUID actor) throws Exception {
        return json(perform(post("/api/teams/" + team + "/projects")
                .header("Idempotency-Key", UUID.randomUUID().toString()).contentType(MediaType.APPLICATION_JSON)
                .content(jsonMapper.writeValueAsString(Map.of("name", name))), actor), 201).get("projectId")
                .asString();
    }

    private String createLabel(String team, String name, UUID actor) throws Exception {
        return json(perform(post("/api/teams/" + team + "/labels").contentType(MediaType.APPLICATION_JSON)
                .content(jsonMapper.writeValueAsString(Map.of("name", name))), actor), 201).get("labelId").asString();
    }

    private void hideLabel(String labelId) throws Exception {
        assertThat(perform(patch("/api/teams/" + teamId + "/labels/" + labelId)
                .contentType(MediaType.APPLICATION_JSON).content("{\"version\":0,\"hidden\":true}"), teamAdmin)
                .getStatus()).isEqualTo(200);
    }

    private String createField(String target, String label, String kind, boolean required) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("target", target);
        body.put("label", label);
        body.put("kind", kind);
        body.put("required", required);
        return json(perform(post("/api/teams/" + teamId + "/custom-fields").contentType(MediaType.APPLICATION_JSON)
                .content(jsonMapper.writeValueAsString(body)), teamAdmin), 201).get("fieldId").asString();
    }

    private void hideField(String fieldId) throws Exception {
        assertThat(perform(patch("/api/teams/" + teamId + "/custom-fields/" + fieldId)
                .contentType(MediaType.APPLICATION_JSON).content("{\"version\":0,\"hidden\":true}"), teamAdmin)
                .getStatus()).isEqualTo(200);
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

    private void insertOrgMembership(UUID account, String kind) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        jdbc.sql("""
                        INSERT INTO org_membership (id, org_id, account_id, kind, org_admin, state, joined_via,
                            expires_at, created_at, updated_at, version, admission_review)
                        VALUES (:id, :org, :account, :kind, FALSE, 'ACTIVE', 'INVITATION', :expires, :now, :now, 0,
                            FALSE)
                        """)
                .param("id", UUID.randomUUID().toString())
                .param("org", orgId)
                .param("account", account.toString())
                .param("kind", kind)
                .param("expires", "GUEST".equals(kind) ? now.plusDays(60) : null)
                .param("now", now)
                .update();
    }

    private void insertTeamMembership(String team, UUID account, String role, LocalDateTime expiresAt,
            String state) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        jdbc.sql("""
                        INSERT INTO team_membership (id, team_id, account_id, role, state, joined_via, expires_at,
                            created_at, updated_at, version)
                        VALUES (:id, :team, :account, :role, :state, 'DIRECT', :expires, :now, :now, 0)
                        """)
                .param("id", UUID.randomUUID().toString())
                .param("team", team)
                .param("account", account.toString())
                .param("role", role)
                .param("state", state)
                .param("expires", expiresAt)
                .param("now", now)
                .update();
    }

    private int count(String sql) {
        return jdbc.sql(sql).query(Integer.class).single();
    }

    private List<String> logs(String action) {
        return jdbc.sql("""
                        SELECT after_value FROM team_activity_log WHERE team_id = :team AND action = :action
                        ORDER BY occurred_at
                        """)
                .param("team", teamId).param("action", action).query((rs, rowNum) -> String.valueOf(
                        rs.getString("after_value"))).list();
    }

    private List<String> stateLogs() {
        return jdbc.sql("""
                        SELECT before_value, after_value FROM team_activity_log
                        WHERE team_id = :team AND action = 'TASK_STATE_CHANGED'
                        ORDER BY occurred_at
                        """)
                .param("team", teamId).query((rs, rowNum) -> rs.getString("before_value") + ">"
                        + rs.getString("after_value")).list();
    }

    private static List<String> itemTexts(JsonNode detail) {
        List<String> items = new ArrayList<>();
        detail.get("items").forEach(item -> items.add(item.get("content").asString() + "/"
                + item.get("effortMinutes").asInt() + "/" + item.get("done").asBoolean()));
        return items;
    }

    private static List<String> texts(JsonNode array) {
        List<String> texts = new ArrayList<>();
        array.forEach(node -> texts.add(node.asString()));
        return texts;
    }

    private static List<String> titles(JsonNode page) {
        List<String> titles = new ArrayList<>();
        page.get("items").forEach(item -> titles.add(item.get("title").asString()));
        return titles;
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
