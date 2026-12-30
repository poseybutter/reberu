package reberu.project;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static reberu.TestCsrf.csrfToken;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(properties = "reberu.project.max-members=3")
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class ProjectTest {

    private static final List<String> TABLES = List.of("project_field_value", "project_member", "project",
            "org_activity_log", "team_activity_log", "team_custom_field", "team_task_label", "team_membership",
            "team", "job_type", "org_membership", "organization", "api_idempotency_key", "account_consent",
            "account");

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
    Projects projects;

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
    }

    @Test
    @DisplayName("만들기: 201, 이름·설명 앞뒤 공백 정리, 대표 담당자는 멤버에 자동 포함, 중복 멤버는 하나, 활동 기록, 같은 키는 같은 응답")
    void createsProject() throws Exception {
        String field = createField("PROJECT", "고객사", "TEXT", false);
        Map<String, Object> body = body(" 별빛 정원 ", " 첫 줄\n둘째 줄 ", member, List.of(viewer, member),
                "2027-03-01", "2027-06-30", List.of(Map.of("fieldId", field, "value", " 하늘 상회 ")));
        String key = UUID.randomUUID().toString();

        MockHttpServletResponse first = create(body, key, teamAdmin);
        String id = json(first, 201).get("projectId").asString();
        MockHttpServletResponse again = create(body, key, teamAdmin);

        assertThat(again.getStatus()).isEqualTo(201);
        assertThat(again.getContentAsString()).isEqualTo(first.getContentAsString());
        JsonNode detail = json(perform(get(path() + "/" + id), guest), 200);
        assertThat(detail.get("name").asString()).isEqualTo("별빛 정원");
        assertThat(detail.get("description").asString()).isEqualTo("첫 줄\n둘째 줄");
        assertThat(detail.get("leadId").asString()).isEqualTo(member.toString());
        assertThat(detail.get("leadName").asString()).isEqualTo("member");
        assertThat(memberIds(detail)).containsExactly(member.toString(), viewer.toString());
        assertThat(detail.get("startDate").asString()).isEqualTo("2027-03-01");
        assertThat(detail.get("endDate").asString()).isEqualTo("2027-06-30");
        assertThat(detail.get("fields").get(0).get("fieldId").asString()).isEqualTo(field);
        assertThat(detail.get("fields").get(0).get("value").asString()).isEqualTo("하늘 상회");
        assertThat(detail.get("state").asString()).isEqualTo("ACTIVE");
        assertThat(detail.get("version").asInt()).isZero();
        assertThat(count("SELECT COUNT(*) FROM project")).isOne();
        assertThat(logs("PROJECT_CREATED")).containsExactly("null");
        assertThat(projects.state(UUID.fromString(teamId), UUID.fromString(id))).contains(Projects.State.ACTIVE);
        assertThat(projects.state(UUID.fromString(otherTeamId), UUID.fromString(id))).isEmpty();
    }

    @Test
    @DisplayName("검사: 이름 빈칸·41자·보이지 않는 문자, 설명 1001자·탭, 시작일 > 끝일, 읽기 전용 대표 담당자, 멤버 상한, 이름 길이는 공백 자른 뒤 코드 포인트")
    void validatesProject() throws Exception {
        assertThat(fields(create(body(" ", null, null, null, null, null, null)))).containsExactly("name:REQUIRED");
        assertThat(fields(create(body(null, null, null, null, null, null, null)))).containsExactly("name:REQUIRED");
        assertThat(fields(create(body("가".repeat(41), null, null, null, null, null, null))))
                .containsExactly("name:TOO_LONG");
        assertThat(fields(create(body("별빛​정원", null, null, null, null, null, null))))
                .containsExactly("name:INVALID_FORMAT");
        assertThat(fields(create(body("별빛 정원", "가".repeat(1001), null, null, null, null, null))))
                .containsExactly("description:TOO_LONG");
        assertThat(fields(create(body("별빛 정원", "첫 줄\t둘째", null, null, null, null, null))))
                .containsExactly("description:INVALID_FORMAT");
        assertThat(fields(create(body("별빛\u2028정원", null, null, null, null, null, null))))
                .containsExactly("name:INVALID_FORMAT");
        assertThat(fields(create(body("별빛 정원", "첫 줄\u2028둘째", null, null, null, null, null))))
                .containsExactly("description:INVALID_FORMAT");
        assertThat(fields(create(body("별빛 정원", "첫 줄\u2029둘째", null, null, null, null, null))))
                .containsExactly("description:INVALID_FORMAT");
        assertThat(fields(create(body("별빛 정원", null, null, null, "2027-03-02", "2027-03-01", null))))
                .containsExactly("endDate:NOT_ALLOWED_VALUE");
        assertThat(fields(create(body("별빛 정원", null, viewer, null, null, null, null))))
                .containsExactly("leadId:NOT_ALLOWED_VALUE");
        assertThat(fields(create(body("별빛 정원", null, member, List.of(viewer, guest, teamAdmin), null, null,
                null)))).containsExactly("memberIds:TOO_LONG");
        assertThat(count("SELECT COUNT(*) FROM project")).isZero();

        assertThat(create(body(SUPPLEMENTARY.repeat(40), "가".repeat(1000), member, List.of(viewer, guest),
                "2027-03-01", "2027-03-01", null)).getStatus()).isEqualTo(201);
        assertThat(create(body("  " + "가".repeat(40) + "  ", null, null, null, null, null, null)).getStatus())
                .isEqualTo(201);
        String trimmed = json(create(body("끝 탭", "\t설명\t", null, null, null, null, null)), 201)
                .get("projectId").asString();
        assertThat(json(perform(get(path() + "/" + trimmed), member), 200).get("description").asString())
                .isEqualTo("설명");
        String edged = json(create(body("\u2028양끝 구분\u2029", "\u2029설명\u2028", null, null, null,
                null, null)), 201).get("projectId").asString();
        JsonNode edgedView = json(perform(get(path() + "/" + edged), member), 200);
        assertThat(edgedView.get("name").asString()).isEqualTo("양끝 구분");
        assertThat(edgedView.get("description").asString()).isEqualTo("설명");
        String crlf = json(create(body("윈도 줄바꿈", "첫 줄\r\n둘째 줄\r\n", null, null, null, null, null)),
                201).get("projectId").asString();
        assertThat(json(perform(get(path() + "/" + crlf), member), 200).get("description").asString())
                .isEqualTo("첫 줄\n둘째 줄");
        assertThat(fields(create(body("단독 CR", "첫 줄\r둘째 줄", null, null, null, null, null))))
                .containsExactly("description:INVALID_FORMAT");
        assertThat(perform(post(path()).contentType(MediaType.APPLICATION_JSON)
                .content(jsonMapper.writeValueAsString(body("키 없음", null, null, null, null, null, null))),
                teamAdmin).getStatus()).isEqualTo(400);
    }

    @Test
    @DisplayName("SEC-AUTHZ-10: 다른 팀 멤버·조직 밖 계정·정지된 팀원·만료된 손님을 대표 담당자나 멤버로 고르면 404")
    void rejectsMembersOutsideTeam() throws Exception {
        UUID suspended = newAccount("suspended");
        insertOrgMembership(suspended, "MEMBER");
        insertTeamMembership(teamId, suspended, "TEAM_MEMBER", null, "SUSPENDED");
        UUID expired = newAccount("expired");
        insertOrgMembership(expired, "GUEST");
        insertTeamMembership(teamId, expired, "TEAM_MEMBER", LocalDateTime.now(ZoneOffset.UTC).minusMinutes(1),
                "ACTIVE");

        assertThat(code(create(body("별빛 정원", null, otherTeamAdmin, null, null, null, null)), 404))
                .isEqualTo("NOT_FOUND");
        assertThat(code(create(body("별빛 정원", null, null, List.of(member, outsider), null, null, null)), 404))
                .isEqualTo("NOT_FOUND");
        assertThat(create(body("별빛 정원", null, suspended, null, null, null, null)).getStatus()).isEqualTo(404);
        assertThat(create(body("별빛 정원", null, null, List.of(expired), null, null, null)).getStatus())
                .isEqualTo(404);
        assertThat(count("SELECT COUNT(*) FROM project")).isZero();
    }

    @Test
    @DisplayName("추가 항목: 프로젝트 대상의 숨기지 않은 칸만, 필수 칸, 중복, 한 줄 글의 줄바꿈 거부, 메모는 줄바꿈 허용, 값 길이는 코드 포인트")
    void validatesFieldValues() throws Exception {
        String client = createField("PROJECT", "고객사", "TEXT", true);
        String memo = createField("PROJECT", "메모", "MEMO", false);
        String taskField = createField("TASK", "환경", "TEXT", false);
        String hidden = createField("PROJECT", "예전 칸", "TEXT", false);
        hideField(hidden);

        assertThat(fields(create(projectWith(List.of())))).containsExactly("fields:REQUIRED");
        assertThat(fields(create(projectWith(List.of(value(client, " ")))))).containsExactly("fields:REQUIRED");
        assertThat(fields(create(projectWith(List.of(value(client, "하늘"), value(taskField, "운영"))))))
                .containsExactly("fields:NOT_ALLOWED_VALUE");
        assertThat(fields(create(projectWith(List.of(value(client, "하늘"), value(hidden, "옛 값"))))))
                .containsExactly("fields:NOT_ALLOWED_VALUE");
        assertThat(fields(create(projectWith(List.of(value(client, "하늘"),
                value(UUID.randomUUID().toString(), "없는 칸")))))).containsExactly("fields:NOT_ALLOWED_VALUE");
        assertThat(fields(create(projectWith(List.of(value(client, "하늘"), value(client, "바다"))))))
                .containsExactly("fields:DUPLICATE");
        assertThat(fields(create(projectWith(List.of(value(client, "하늘\n바다")))))).containsExactly(
                "fields:INVALID_FORMAT");
        assertThat(fields(create(projectWith(List.of(value(client, "하늘"), value(memo, "가".repeat(2001)))))))
                .containsExactly("fields:TOO_LONG");
        assertThat(fields(create(projectWith(List.of(value(client, "하늘\r\n바다")))))).containsExactly(
                "fields:INVALID_FORMAT");
        assertThat(fields(create(projectWith(List.of(value(client, "하늘"), value(memo, "하늘\r바다"))))))
                .containsExactly("fields:INVALID_FORMAT");
        assertThat(count("SELECT COUNT(*) FROM project")).isZero();

        String id = json(create(projectWith(List.of(value(client, "하늘"),
                value(memo, " " + SUPPLEMENTARY.repeat(1998) + "\n끝 ")))), 201).get("projectId").asString();
        JsonNode detail = json(perform(get(path() + "/" + id), member), 200);
        assertThat(detail.get("fields")).hasSize(2);
        assertThat(detail.get("fields").get(1).get("value").asString()).isEqualTo(SUPPLEMENTARY.repeat(1998) + "\n끝");
        String crlf = json(create(projectWith(List.of(value(client, "하늘"), value(memo, "하늘\r\n바다")))), 201)
                .get("projectId").asString();
        assertThat(json(perform(get(path() + "/" + crlf), member), 200).get("fields").get(1).get("value").asString())
                .isEqualTo("하늘\n바다");
    }

    @Test
    @DisplayName("고치기: 통째로 바꾸기(빈 칸은 지움), 버전 어긋나면 409, 바뀐 것 없으면 버전·기록 그대로, 숨긴 칸 값은 유지, 이름 길이는 코드 포인트")
    void updatesProject() throws Exception {
        String client = createField("PROJECT", "고객사", "TEXT", false);
        String old = createField("PROJECT", "예전 칸", "TEXT", false);
        String id = json(create(body("별빛 정원", "설명", member, List.of(viewer), "2027-03-01", "2027-06-30",
                List.of(value(client, "하늘"), value(old, "옛 값")))), 201).get("projectId").asString();
        hideField(old);

        JsonNode changed = json(update(id, 0, body(" 달빛 정원 ", null, teamAdmin, List.of(member), null,
                "2027-07-31", List.of())), 200);

        assertThat(changed.get("name").asString()).isEqualTo("달빛 정원");
        assertThat(changed.get("description").isNull()).isTrue();
        assertThat(changed.get("leadId").asString()).isEqualTo(teamAdmin.toString());
        assertThat(memberIds(changed)).containsExactlyInAnyOrder(member.toString(), teamAdmin.toString());
        assertThat(changed.get("startDate").isNull()).isTrue();
        assertThat(changed.get("endDate").asString()).isEqualTo("2027-07-31");
        assertThat(changed.get("fields")).isEmpty();
        assertThat(changed.get("version").asInt()).isOne();
        assertThat(logs("PROJECT_CHANGED")).containsExactly(
                "name;description;leadId;startDate=;endDate=2027-07-31;members;fields");
        assertThat(jdbc.sql("SELECT content FROM project_field_value WHERE field_id = :field").param("field", old)
                .query(String.class).single()).isEqualTo("옛 값");

        assertThat(code(update(id, 0, body("다시", null, null, null, null, null, null)), 409))
                .isEqualTo("VERSION_CONFLICT");
        Map<String, Object> same = body("달빛 정원", null, teamAdmin, List.of(member), null, "2027-07-31", null);
        assertThat(json(update(id, 1, same), 200).get("version").asInt()).isOne();
        assertThat(logs("PROJECT_CHANGED")).hasSize(1);

        assertThat(fields(update(id, 1, body("가".repeat(41), null, null, null, null, null, null))))
                .containsExactly("name:TOO_LONG");
        assertThat(fields(update(id, 1, body("별빛 정원", "가".repeat(1001), null, null, null, null, null))))
                .containsExactly("description:TOO_LONG");
        assertThat(json(update(id, 1, body("  " + SUPPLEMENTARY.repeat(40) + "  ", null, null, null, null, null,
                null)), 200).get("name").asString()).isEqualTo(SUPPLEMENTARY.repeat(40));
        Map<String, Object> noVersion = body("버전 없음", null, null, null, null, null, null);
        assertThat(perform(patch(path() + "/" + id).contentType(MediaType.APPLICATION_JSON)
                .content(jsonMapper.writeValueAsString(noVersion)), teamAdmin).getStatus()).isEqualTo(400);
        JsonNode kept = json(perform(get(path() + "/" + id), member), 200);
        assertThat(kept.get("name").asString()).isEqualTo(SUPPLEMENTARY.repeat(40));
        assertThat(kept.get("version").asInt()).isEqualTo(2);
    }

    @Test
    @DisplayName("보관·복원: 204, 보관된 프로젝트는 고치기 409 READ_ONLY·상세는 보임, 반복하면 409 ALREADY_PROCESSED, 활동 기록")
    void archivesAndRestoresProject() throws Exception {
        String id = json(create(body("별빛 정원", null, null, null, null, null, null)), 201).get("projectId")
                .asString();

        assertThat(perform(post(path() + "/" + id + "/archive"), teamAdmin).getStatus()).isEqualTo(204);
        assertThat(code(perform(post(path() + "/" + id + "/archive"), teamAdmin), 409))
                .isEqualTo("ALREADY_PROCESSED");
        assertThat(code(update(id, 1, body("고치기", null, null, null, null, null, null)), 409))
                .isEqualTo("READ_ONLY");
        assertThat(json(perform(get(path() + "/" + id), member), 200).get("state").asString())
                .isEqualTo("ARCHIVED");
        assertThat(projects.state(UUID.fromString(teamId), UUID.fromString(id))).contains(Projects.State.ARCHIVED);
        assertThat(json(perform(get(path()), member), 200).get("items")).isEmpty();
        assertThat(names(json(perform(get(path() + "?state=ARCHIVED"), member), 200))).containsExactly("별빛 정원");

        assertThat(perform(post(path() + "/" + id + "/restore"), orgAdmin).getStatus()).isEqualTo(204);
        assertThat(code(perform(post(path() + "/" + id + "/restore"), teamAdmin), 409))
                .isEqualTo("ALREADY_PROCESSED");
        assertThat(json(perform(get(path() + "/" + id), member), 200).get("version").asInt()).isEqualTo(2);
        assertThat(logs("PROJECT_ARCHIVED")).hasSize(1);
        assertThat(logs("PROJECT_RESTORED")).hasSize(1);
    }

    @Test
    @DisplayName("격리: 다른 팀 경로로는 상세·고치기·보관 404, 팀 밖 사용자 404, 팀원·읽기 전용의 쓰기는 403, 보관된 팀은 쓰기 409 READ_ONLY")
    void isolatesProjects() throws Exception {
        String id = json(create(body("별빛 정원", null, null, null, null, null, null)), 201).get("projectId")
                .asString();
        String otherPath = "/api/teams/" + otherTeamId + "/projects/" + id;

        assertThat(perform(get(otherPath), otherTeamAdmin).getStatus()).isEqualTo(404);
        assertThat(perform(patch(otherPath).contentType(MediaType.APPLICATION_JSON)
                .content(jsonMapper.writeValueAsString(update(0, body("가로채기", null, null, null, null, null,
                        null)))), otherTeamAdmin).getStatus()).isEqualTo(404);
        assertThat(perform(post(otherPath + "/archive"), otherTeamAdmin).getStatus()).isEqualTo(404);
        assertThat(perform(get(path() + "/" + id), outsider).getStatus()).isEqualTo(404);
        assertThat(perform(get(path() + "/" + UUID.randomUUID()), member).getStatus()).isEqualTo(404);
        assertThat(code(create(body("팀원 프로젝트", null, null, null, null, null, null), UUID.randomUUID()
                .toString(), member), 403)).isEqualTo("FORBIDDEN_ACTION");
        assertThat(code(perform(post(path() + "/" + id + "/archive"), viewer), 403)).isEqualTo("FORBIDDEN_ACTION");

        jdbc.sql("UPDATE team SET state = 'ARCHIVED' WHERE id = :team").param("team", teamId).update();
        assertThat(perform(get(path()), member).getStatus()).isEqualTo(200);
        assertThat(code(create(body("보관 뒤", null, null, null, null, null, null)), 409)).isEqualTo("READ_ONLY");
        assertThat(jdbc.sql("SELECT name FROM project WHERE id = :id").param("id", id).query(String.class).single())
                .isEqualTo("별빛 정원");
    }

    @Test
    @DisplayName("목록: 최신부터 커서 페이지, 이름 검색은 대소문자 무시·특수 문자 그대로, 내 프로젝트만, 대표 담당자 이름과 멤버 수, 검색어 41자는 400")
    void listsProjects() throws Exception {
        create(body("Alpha 정원", null, member, List.of(viewer), null, null, null));
        create(body("50% 할인 기획", null, null, List.of(viewer), null, null, null));
        create(body("베타 정원", null, null, null, null, null, null));

        JsonNode first = json(perform(get(path() + "?limit=2"), member), 200);
        assertThat(names(first)).containsExactly("베타 정원", "50% 할인 기획");
        String next = first.get("nextCursor").asString();
        JsonNode second = json(perform(get(path() + "?limit=2&cursor=" + next), member), 200);
        assertThat(names(second)).containsExactly("Alpha 정원");
        assertThat(second.get("nextCursor").isNull()).isTrue();
        assertThat(second.get("items").get(0).get("leadName").asString()).isEqualTo("member");
        assertThat(second.get("items").get(0).get("memberCount").asInt()).isEqualTo(2);

        assertThat(names(json(perform(get(path()).param("q", "alpha"), member), 200))).containsExactly("Alpha 정원");
        assertThat(names(json(perform(get(path()).param("q", "%"), member), 200))).containsExactly("50% 할인 기획");
        assertThat(names(json(perform(get(path()).param("q", "_"), member), 200))).isEmpty();
        assertThat(names(json(perform(get(path() + "?mine=true"), viewer), 200)))
                .containsExactly("50% 할인 기획", "Alpha 정원");
        assertThat(fields(perform(get(path()).param("q", "가".repeat(41)), member))).containsExactly("q:TOO_LONG");
        assertThat(perform(get(path() + "?limit=2&state=ARCHIVED&cursor=" + next), member).getStatus())
                .isEqualTo(400);

        String longName = SUPPLEMENTARY.repeat(40);
        String longOne = json(create(body(longName, null, null, null, null, null, null)), 201).get("projectId")
                .asString();
        String longTwo = json(create(body(longName, null, null, null, null, null, null)), 201).get("projectId")
                .asString();
        JsonNode longFirst = json(perform(get(path()).param("q", longName).param("limit", "1"), member), 200);
        JsonNode longSecond = json(perform(get(path()).param("q", longName).param("limit", "1")
                .param("cursor", longFirst.get("nextCursor").asString()), member), 200);
        assertThat(List.of(longFirst.get("items").get(0).get("id").asString(),
                longSecond.get("items").get(0).get("id").asString())).containsExactlyInAnyOrder(longOne, longTwo);
        assertThat(longFirst.get("items")).hasSize(1);
        assertThat(longSecond.get("items")).hasSize(1);
        assertThat(longSecond.get("nextCursor").isNull()).isTrue();
    }

    @Test
    @DisplayName("RULE-COM-05: 2000~2100년 밖의 시작일·끝일은 만들기·고치기 400, 경계 날짜는 저장")
    void rejectsUnsupportedDates() throws Exception {
        Map<String, Object> valid = body("경계 프로젝트", null, null, null, "2000-01-01", "2100-12-31", null);
        String id = json(create(valid), 201).get("projectId").asString();
        for (String day : List.of("1999-12-31", "2101-01-01", "+999999999-01-01")) {
            for (String field : List.of("startDate", "endDate")) {
                Map<String, Object> invalid = new LinkedHashMap<>(valid);
                invalid.put(field, day);
                assertThat(fields(create(invalid))).containsExactly(field + ":NOT_ALLOWED_VALUE");
                assertThat(fields(update(id, 0, invalid))).containsExactly(field + ":NOT_ALLOWED_VALUE");
            }
        }
        assertThat(count("SELECT COUNT(*) FROM project")).isEqualTo(1);
    }

    private String path() {
        return "/api/teams/" + teamId + "/projects";
    }

    private Map<String, Object> body(String name, String description, UUID leadId, List<UUID> memberIds,
            String startDate, String endDate, List<Map<String, String>> fields) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("description", description);
        body.put("leadId", leadId == null ? null : leadId.toString());
        body.put("memberIds", memberIds == null ? null : memberIds.stream().map(UUID::toString).toList());
        body.put("startDate", startDate);
        body.put("endDate", endDate);
        body.put("fields", fields);
        return body;
    }

    private Map<String, Object> projectWith(List<Map<String, String>> fields) {
        return body("별빛 정원", null, null, null, null, null, fields);
    }

    private static Map<String, String> value(String fieldId, String value) {
        return Map.of("fieldId", fieldId, "value", value);
    }

    private static Map<String, Object> update(int version, Map<String, Object> body) {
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
        return perform(patch(path() + "/" + id).contentType(MediaType.APPLICATION_JSON)
                .content(jsonMapper.writeValueAsString(update(version, body))), teamAdmin);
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

    private static List<String> memberIds(JsonNode detail) {
        List<String> ids = new ArrayList<>();
        detail.get("members").forEach(member -> ids.add(member.get("accountId").asString()));
        return ids;
    }

    private static List<String> names(JsonNode page) {
        List<String> names = new ArrayList<>();
        page.get("items").forEach(item -> names.add(item.get("name").asString()));
        return names;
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
