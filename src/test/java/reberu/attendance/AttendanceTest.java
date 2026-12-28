package reberu.attendance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.groups.Tuple.tuple;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static reberu.TestCsrf.csrfToken;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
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
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import reberu.TestcontainersConfiguration;
import reberu.attendance.repository.AttendanceStreakRepository;
import reberu.attendance.service.AttendanceService;
import reberu.attendance.service.AttendanceService.Board;
import reberu.attendance.service.AttendanceService.Outcome;
import reberu.attendance.service.StreakRecalculation;
import reberu.core.access.MembershipDirectory.Role;
import reberu.core.access.TeamContext;
import reberu.core.account.Accounts;
import reberu.core.account.GoogleProfile;
import reberu.core.auth.security.AccountAuthentication;
import reberu.core.calendar.Workdays;
import reberu.core.support.ErrorCode;
import reberu.core.support.ReberuException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@RecordApplicationEvents
class AttendanceTest {

    private static final List<String> TABLES = List.of("attendance", "attendance_offday_visit", "attendance_streak",
            "org_holiday", "org_activity_log", "team_activity_log", "team_membership", "team", "job_type",
            "org_membership", "organization", "api_idempotency_key", "account_consent", "account");

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    private static final Duration WAIT = Duration.ofSeconds(10);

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
    AttendanceService attendance;

    @Autowired
    Workdays workdays;

    @Autowired
    StreakRecalculation recalculation;

    @MockitoSpyBean
    AttendanceStreakRepository streakRepository;

    private UUID orgAdmin;
    private UUID teamAdmin;
    private UUID member;
    private UUID viewer;
    private UUID guest;
    private String orgId;
    private String teamId;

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
        insertTeamMembership(member, "TEAM_MEMBER", null);
        insertTeamMembership(viewer, "VIEWER", null);
        insertTeamMembership(guest, "TEAM_MEMBER", LocalDateTime.now(ZoneOffset.UTC).plusDays(3));
    }

    @Test
    @DisplayName("RULE-TEST-05·RULE-ATT-01: 같은 근무일 같은 팀에 동시 기록 10개면 출석 1건, 새 기록은 하나뿐")
    void recordsOnceUnderConcurrency() throws Exception {
        TeamContext team = context(member, Role.TEAM_MEMBER);
        Instant at = kst("2027-03-02T09:00:00");
        ExecutorService pool = Executors.newFixedThreadPool(10);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Outcome>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < 10; i++) {
                Instant requestedAt = at.plusMillis(i);
                futures.add(pool.submit(() -> {
                    start.await();
                    return attendance.record(team, requestedAt);
                }));
            }
            start.countDown();
            List<Outcome> outcomes = new ArrayList<>();
            for (Future<Outcome> future : futures) {
                outcomes.add(future.get(30, TimeUnit.SECONDS));
            }
            assertThat(outcomes).filteredOn(outcome -> outcome == Outcome.RECORDED).hasSize(1);
            assertThat(outcomes).filteredOn(outcome -> outcome == Outcome.ALREADY_RECORDED).hasSize(9);
        }
        finally {
            pool.shutdownNow();
        }
        assertThat(count("attendance", member)).isEqualTo(1);
        assertThat(streak(member)).containsExactly(1, "2027-03-02", "2027-03-02");
    }

    @Test
    @DisplayName("RULE-TEST-06·RULE-ATT-03: 토요일·휴일은 접속 기록만 하루 한 건, 이벤트 없음, 금요일과 그다음 근무일의 연속 출석은 이어짐")
    void recordsOffdayVisitsOnly() {
        TeamContext team = context(member, Role.TEAM_MEMBER);
        insertHoliday(LocalDate.parse("2027-03-08"));

        assertThat(attendance.record(team, kst("2027-03-05T09:00:00"))).isEqualTo(Outcome.RECORDED);
        assertThat(attendance.record(team, kst("2027-03-06T10:00:00"))).isEqualTo(Outcome.OFFDAY);
        assertThat(attendance.record(team, kst("2027-03-06T15:00:00"))).isEqualTo(Outcome.OFFDAY);
        assertThat(attendance.record(team, kst("2027-03-08T09:00:00"))).isEqualTo(Outcome.OFFDAY);
        assertThat(attendance.record(team, kst("2027-03-09T09:00:00"))).isEqualTo(Outcome.RECORDED);

        assertThat(count("attendance", member)).isEqualTo(2);
        assertThat(count("attendance_offday_visit", member)).isEqualTo(2);
        assertThat(jdbc.sql("SELECT first_visit_at FROM attendance_offday_visit WHERE account_id = :account"
                        + " AND day = :day").param("account", member.toString()).param("day", LocalDate.parse("2027-03-06"))
                .query(LocalDateTime.class).single()).isEqualTo(LocalDateTime.parse("2027-03-06T01:00:00"));
        assertThat(streak(member)).containsExactly(2, "2027-03-05", "2027-03-09");
        assertThat(events.stream(AttendanceRecorded.class)).extracting(AttendanceRecorded::workday)
                .containsExactly(LocalDate.parse("2027-03-05"), LocalDate.parse("2027-03-09"));
    }

    @Test
    @DisplayName("RULE-TEST-07: 월·화 출석이 이어지고 수요일 결석 뒤 목요일은 1부터 다시 셈, 이벤트에 연속 수와 구간 시작일")
    void countsAndResetsStreak() {
        TeamContext team = context(member, Role.TEAM_MEMBER);

        attendance.record(team, kst("2027-03-01T09:00:00"));
        attendance.record(team, kst("2027-03-02T09:00:00"));
        attendance.record(team, kst("2027-03-04T09:00:00"));

        assertThat(events.stream(AttendanceRecorded.class))
                .extracting(AttendanceRecorded::streak, recorded -> recorded.streakStart().toString())
                .containsExactly(tuple(1, "2027-03-01"),
                        tuple(2, "2027-03-01"),
                        tuple(1, "2027-03-04"));
        assertThat(streak(member)).containsExactly(1, "2027-03-04", "2027-03-04");
    }

    @Test
    @DisplayName("RULE-TEST-08·RULE-ATT-08: 연속 3·5·20번째에 문턱 이벤트가 한 번씩, 같은 날 다시 기록해도 다시 내지 않음, 끊긴 뒤 새 구간은 새 시작일로")
    void reachesThresholdsOnce() {
        TeamContext team = context(member, Role.TEAM_MEMBER);
        List<LocalDate> days = workdaysFrom(LocalDate.parse("2027-03-01"), 24);
        for (int i = 0; i < 20; i++) {
            attendance.record(team, kst(days.get(i) + "T09:00:00"));
            attendance.record(team, kst(days.get(i) + "T13:00:00"));
        }
        for (int i = 21; i < 24; i++) {
            attendance.record(team, kst(days.get(i) + "T09:00:00"));
        }

        assertThat(events.stream(AttendanceStreakReached.class))
                .extracting(AttendanceStreakReached::threshold, reached -> reached.streakStart().toString(),
                        AttendanceStreakReached::workday)
                .containsExactly(tuple(3, "2027-03-01", days.get(2)),
                        tuple(5, "2027-03-01", days.get(4)),
                        tuple(20, "2027-03-01", days.get(19)),
                        tuple(3, days.get(21).toString(), days.get(23)));
        assertThat(events.stream(AttendanceRecorded.class)).hasSize(23);
    }

    @Test
    @DisplayName("RULE-TEST-09: 조직 시간대 자정 직전은 금요일 출석, 직후는 토요일 접속 기록")
    void splitsDaysAtOrgMidnight() {
        TeamContext team = context(member, Role.TEAM_MEMBER);

        assertThat(attendance.record(team, Instant.parse("2027-03-05T14:59:59.999Z"))).isEqualTo(Outcome.RECORDED);
        assertThat(attendance.record(team, Instant.parse("2027-03-05T15:00:00Z"))).isEqualTo(Outcome.OFFDAY);

        assertThat(jdbc.sql("SELECT workday FROM attendance WHERE account_id = :account")
                .param("account", member.toString()).query(LocalDate.class).single())
                .isEqualTo(LocalDate.parse("2027-03-05"));
        assertThat(jdbc.sql("SELECT day FROM attendance_offday_visit WHERE account_id = :account")
                .param("account", member.toString()).query(LocalDate.class).single())
                .isEqualTo(LocalDate.parse("2027-03-06"));
    }

    @Test
    @DisplayName("RULE-TEST-11·RULE-ATT-04: 팀 멤버십 없는 조직 관리자가 팀을 열어도 출석이 남지 않고, 도장판은 403")
    void skipsOrgAdminWithoutMembership() throws Exception {
        assertThat(perform(get("/api/teams/" + teamId), orgAdmin).getStatus()).isEqualTo(200);

        assertThat(count("attendance", orgAdmin) + count("attendance_offday_visit", orgAdmin)).isZero();
        assertThat(json(perform(get(path()), orgAdmin), 403).get("code").asString()).isEqualTo("FORBIDDEN_ACTION");
        assertThat(count("attendance", orgAdmin) + count("attendance_offday_visit", orgAdmin)).isZero();
    }

    @Test
    @DisplayName("RULE-ATT-06·07·13: 손님·읽기 전용도 팀 API 요청 뒤 하루 한 번 남고, 같은 날 다음 요청은 캐시로 DB에 쓰지 않음")
    void recordsGuestsAndViewersOncePerDay() throws Exception {
        LocalDate today = LocalDate.now(SEOUL);
        boolean workday = workdays.isWorkday(UUID.fromString(orgId), today);
        String table = workday ? "attendance" : "attendance_offday_visit";

        int viewerStatus = perform(get("/api/teams/" + teamId + "/members"), viewer).getStatus();
        int guestStatus = perform(get("/api/teams/" + teamId + "/tasks"), guest).getStatus();
        assumeSameDay(today);
        assertThat(viewerStatus).isEqualTo(200);
        assertThat(guestStatus).isEqualTo(200);
        assertThat(count(table, viewer)).isEqualTo(1);
        assertThat(count(table, guest)).isEqualTo(1);

        jdbc.sql("DELETE FROM " + table).update();
        int againStatus = perform(get("/api/teams/" + teamId), viewer).getStatus();
        assumeSameDay(today);
        assertThat(againStatus).isEqualTo(200);
        assertThat(count(table, viewer)).isZero();
    }

    @Test
    @DisplayName("RULE-ATT-14: 보관된 팀은 출석을 남기지 않고, 요청은 그대로 성공")
    void skipsArchivedTeam() throws Exception {
        assertThat(perform(post("/api/orgs/" + orgId + "/teams/" + teamId + "/archive"), orgAdmin).getStatus())
                .isEqualTo(204);

        assertThat(perform(get("/api/teams/" + teamId), member).getStatus()).isEqualTo(200);
        assertThat(count("attendance", member) + count("attendance_offday_visit", member)).isZero();
        TeamContext team = context(member, Role.TEAM_MEMBER);
        assertThatThrownBy(() -> attendance.record(team, kst("2027-03-02T09:00:00")))
                .isInstanceOfSatisfying(ReberuException.class,
                        rejected -> assertThat(rejected.code()).isEqualTo(ErrorCode.READ_ONLY));
        assertThat(count("attendance", member)).isZero();
    }

    @Test
    @DisplayName("RULE-ATT-13·API: 도장판은 이 요청으로 오늘 출석을 먼저 남기고 이번 달을 보여 줌, 남의 출석은 보이지 않음, 기간 검사")
    void showsBoard() throws Exception {
        LocalDate today = LocalDate.now(SEOUL);
        boolean workday = workdays.isWorkday(UUID.fromString(orgId), today);
        LocalDate first = today.withDayOfMonth(1);
        insertAttendance(viewer, today);

        MockHttpServletResponse response = perform(get(path()), member);
        assumeSameDay(today);
        JsonNode board = json(response, 200);

        assertThat(board.get("from").asString()).isEqualTo(first.toString());
        assertThat(board.get("to").asString()).isEqualTo(first.plusMonths(1).minusDays(1).toString());
        assertThat(board.get("days")).hasSize(today.lengthOfMonth());
        assertThat(board.get("today").get("day").asString()).isEqualTo(today.toString());
        assertThat(board.get("today").get("workday").asBoolean()).isEqualTo(workday);
        assertThat(board.get("today").get("attended").asBoolean()).isEqualTo(workday);
        assertThat(board.get("streak").get("current").asInt()).isEqualTo(workday ? 1 : 0);
        JsonNode todayCell = board.get("days").get(today.getDayOfMonth() - 1);
        assertThat(todayCell.get("attended").asBoolean()).isEqualTo(workday);
        assertThat(todayCell.get("workday").asBoolean()).isEqualTo(workday);

        assertThat(json(perform(get(path()).param("from", first.toString())
                .param("to", first.plusDays(61).toString()), member), 200).get("days")).hasSize(62);
        assertThat(fields(perform(get(path()).param("from", first.toString()), member)))
                .containsExactly("to:REQUIRED");
        assertThat(fields(perform(get(path()).param("from", first.toString())
                .param("to", first.plusDays(62).toString()), member))).containsExactly("to:NOT_ALLOWED_VALUE");
        assertThat(fields(perform(get(path()).param("from", first.toString())
                .param("to", first.minusDays(1).toString()), member))).containsExactly("to:NOT_ALLOWED_VALUE");
    }

    @Test
    @DisplayName("RULE-ATT-17: 마지막 출석이 오늘 바로 앞 근무일이면 저장된 연속 수, 더 오래됐으면 0")
    void showsStreakOnlyWhileUnbroken() {
        LocalDate today = LocalDate.now(SEOUL);
        List<LocalDate> before = workdays.workdaysBetween(UUID.fromString(orgId), today.minusDays(14),
                today.minusDays(1));
        LocalDate previous = before.get(before.size() - 1);
        insertStreak(teamAdmin, 4, previous.minusDays(10), previous);
        insertStreak(viewer, 7, today.minusDays(60), today.minusDays(40));

        Board kept = attendance.board(context(teamAdmin, Role.TEAM_ADMIN), null, null);
        Board broken = attendance.board(context(viewer, Role.VIEWER), null, null);
        assumeSameDay(today);

        assertThat(kept.streak().current()).isEqualTo(4);
        assertThat(kept.streak().start()).isEqualTo(previous.minusDays(10));
        assertThat(broken.streak().current()).isZero();
        assertThat(broken.streak().start()).isNull();
    }

    @Test
    @DisplayName("RULE-TEST-10·RULE-ATT-10·12·20: 휴일을 넣으면 끊긴 구간이 이어지고 빼면 다시 갈라짐, 출석 기록은 그대로, 두 번 실행해도 같음")
    void recalculatesStreakOnHolidayChange() {
        TeamContext team = context(member, Role.TEAM_MEMBER);
        for (String day : List.of("2027-03-01", "2027-03-02", "2027-03-04", "2027-03-05")) {
            attendance.record(team, kst(day + "T09:00:00"));
        }
        assertThat(streak(member)).containsExactly(2, "2027-03-04", "2027-03-05");
        UUID org = UUID.fromString(orgId);
        LocalDate wednesday = LocalDate.parse("2027-03-03");

        insertHoliday(wednesday);
        recalculation.recalculate(org, wednesday);
        recalculation.recalculate(org, wednesday);

        assertThat(streak(member)).containsExactly(4, "2027-03-01", "2027-03-05");
        assertThat(count("attendance", member)).isEqualTo(4);
        assertThat(events.stream(AttendanceStreakReached.class))
                .extracting(AttendanceStreakReached::threshold, reached -> reached.streakStart().toString(),
                        AttendanceStreakReached::workday)
                .containsExactly(tuple(3, "2027-03-01", LocalDate.parse("2027-03-04")));

        jdbc.sql("DELETE FROM org_holiday").update();
        recalculation.recalculate(org, wednesday);
        recalculation.recalculate(org, wednesday);

        assertThat(streak(member)).containsExactly(2, "2027-03-04", "2027-03-05");
        assertThat(count("attendance", member)).isEqualTo(4);
        assertThat(events.stream(AttendanceStreakReached.class)).hasSize(1);
    }

    @Test
    @DisplayName("RULE-ATT-11·20: 재계산으로 연속 수가 줄어도 이미 지급한 연속 보너스는 회수하지 않음")
    void keepsStreakBonusWhenRecalculationShortensStreak() throws Exception {
        TeamContext team = context(member, Role.TEAM_MEMBER);
        UUID org = UUID.fromString(orgId);
        LocalDate wednesday = LocalDate.parse("2027-03-03");
        insertHoliday(wednesday);
        for (String day : List.of("2027-03-01", "2027-03-02", "2027-03-04")) {
            attendance.record(team, kst(day + "T09:00:00"));
        }
        awaitStreakBonuses(member, List.of(5));

        jdbc.sql("DELETE FROM org_holiday").update();
        recalculation.recalculate(org, wednesday);

        assertThat(streak(member)).containsExactly(1, "2027-03-04", "2027-03-04");
        assertThat(streakBonuses(member)).containsExactly(5);
    }

    @Test
    @DisplayName("RULE-ATT-08·20: 휴일을 넣어 두 구간이 합쳐지면 새 시작일의 문턱 보너스를 다시 지급")
    void grantsAgainWhenMergedRunGetsNewStart() throws Exception {
        TeamContext team = context(member, Role.TEAM_MEMBER);
        for (String day : List.of("2027-03-01", "2027-03-02", "2027-03-04", "2027-03-05", "2027-03-08")) {
            attendance.record(team, kst(day + "T09:00:00"));
        }
        awaitStreakBonuses(member, List.of(5));
        LocalDate wednesday = LocalDate.parse("2027-03-03");

        insertHoliday(wednesday);
        recalculation.recalculate(UUID.fromString(orgId), wednesday);

        assertThat(streak(member)).containsExactly(5, "2027-03-01", "2027-03-08");
        awaitStreakBonuses(member, List.of(5, 5, 20));
    }

    private List<Integer> streakBonuses(UUID account) {
        return jdbc.sql("""
                        SELECT amount FROM exp_ledger
                        WHERE team_id = :team AND account_id = :account AND source = 'STREAK_BONUS'
                        ORDER BY amount
                        """)
                .param("team", teamId).param("account", account.toString())
                .query(Integer.class).list();
    }

    private void awaitStreakBonuses(UUID account, List<Integer> expected) throws InterruptedException {
        Instant deadline = Instant.now().plus(WAIT);
        while (!streakBonuses(account).equals(expected) && Instant.now().isBefore(deadline)) {
            Thread.sleep(50);
        }
        assertThat(streakBonuses(account)).containsExactlyElementsOf(expected);
    }

    @Test
    @DisplayName("RULE-ATT-18: 휴일을 뺀 뒤 재계산보다 출석이 먼저 와도 옛 달력의 캐시를 늘리지 않고 문턱 이벤트를 내지 않음")
    void recordsFromAttendanceBeforeRecalculation() {
        TeamContext team = context(member, Role.TEAM_MEMBER);
        for (String day : List.of("2027-03-01", "2027-03-03")) {
            attendance.record(team, kst(day + "T09:00:00"));
        }
        UUID org = UUID.fromString(orgId);
        LocalDate tuesday = LocalDate.parse("2027-03-02");
        insertHoliday(tuesday);
        recalculation.recalculate(org, tuesday);
        assertThat(streak(member)).containsExactly(2, "2027-03-01", "2027-03-03");

        jdbc.sql("DELETE FROM org_holiday").update();
        attendance.record(team, kst("2027-03-04T09:00:00"));

        assertThat(streak(member)).containsExactly(2, "2027-03-03", "2027-03-04");
        assertThat(events.stream(AttendanceRecorded.class))
                .extracting(AttendanceRecorded::workday, AttendanceRecorded::streak,
                        recorded -> recorded.streakStart().toString())
                .last().isEqualTo(tuple(LocalDate.parse("2027-03-04"), 2, "2027-03-03"));
        assertThat(events.stream(AttendanceStreakReached.class)).isEmpty();

        recalculation.recalculate(org, tuesday);
        assertThat(streak(member)).containsExactly(2, "2027-03-03", "2027-03-04");
        assertThat(events.stream(AttendanceStreakReached.class)).isEmpty();
    }

    @Test
    @DisplayName("RULE-ATT-10: 휴일 API로 넣고 빼면 이벤트를 받아 연속 출석이 다시 계산됨")
    void recalculatesStreakFromHolidayApi() throws Exception {
        TeamContext team = context(member, Role.TEAM_MEMBER);
        for (String day : List.of("2027-03-02", "2027-03-04")) {
            attendance.record(team, kst(day + "T09:00:00"));
        }
        assertThat(streak(member)).containsExactly(1, "2027-03-04", "2027-03-04");

        String holidayId = json(perform(post("/api/orgs/" + orgId + "/holidays")
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(jsonMapper.writeValueAsString(Map.of("day", "2027-03-03", "name", "쉬는 날"))), orgAdmin),
                201).get("holidayId").asString();
        await().atMost(WAIT).untilAsserted(() ->
                assertThat(streak(member)).containsExactly(2, "2027-03-02", "2027-03-04"));

        assertThat(perform(delete("/api/orgs/" + orgId + "/holidays/" + holidayId), orgAdmin).getStatus())
                .isEqualTo(204);
        await().atMost(WAIT).untilAsserted(() ->
                assertThat(streak(member)).containsExactly(1, "2027-03-04", "2027-03-04"));
        assertThat(count("attendance", member)).isEqualTo(2);
    }

    @Test
    @DisplayName("RULE-ATT-12·21: 한 팀 재계산이 실패해도 다른 팀은 반영되고, 실패는 다시 시도하도록 예외로 알림")
    void isolatesTeamFailures() throws Exception {
        String otherTeamId = createTeam("디자인 팀", teamAdmin);
        LocalDate wednesday = LocalDate.parse("2027-03-03");
        for (String team : List.of(teamId, otherTeamId)) {
            for (String day : List.of("2027-03-02", "2027-03-04")) {
                insertAttendance(team, teamAdmin, LocalDate.parse(day));
            }
            insertStreak(team, teamAdmin, 1, LocalDate.parse("2027-03-04"), LocalDate.parse("2027-03-04"));
        }
        insertHoliday(wednesday);
        doThrow(new IllegalStateException("재계산 실패 시험")).when(streakRepository)
                .findForUpdate(eq(UUID.fromString(teamId)), any());

        assertThatThrownBy(() -> recalculation.recalculate(UUID.fromString(orgId), wednesday))
                .isInstanceOf(IllegalStateException.class);

        assertThat(streak(teamId, teamAdmin)).containsExactly(1, "2027-03-04", "2027-03-04");
        assertThat(streak(otherTeamId, teamAdmin)).containsExactly(2, "2027-03-02", "2027-03-04");

        reset(streakRepository);
        recalculation.recalculate(UUID.fromString(orgId), wednesday);

        assertThat(streak(teamId, teamAdmin)).containsExactly(2, "2027-03-02", "2027-03-04");
        assertThat(streak(otherTeamId, teamAdmin)).containsExactly(2, "2027-03-02", "2027-03-04");
    }

    @Test
    @DisplayName("RULE-ATT-09·19: 출석한 근무일이 모두 휴일이 되면 연속 출석 캐시를 지우고, 휴일을 빼면 출석 기록에서 다시 만듦")
    void dropsStreakWithoutWorkdays() {
        TeamContext team = context(member, Role.TEAM_MEMBER);
        LocalDate wednesday = LocalDate.parse("2027-03-03");
        attendance.record(team, kst("2027-03-03T09:00:00"));

        insertHoliday(wednesday);
        recalculation.recalculate(UUID.fromString(orgId), wednesday);

        assertThat(count("attendance_streak", member)).isZero();
        assertThat(count("attendance", member)).isEqualTo(1);
        assertThat(attendance.board(team, wednesday, wednesday).streak().current()).isZero();

        jdbc.sql("DELETE FROM org_holiday").update();
        recalculation.recalculate(UUID.fromString(orgId), wednesday);

        assertThat(streak(member)).containsExactly(1, "2027-03-03", "2027-03-03");

        attendance.record(team, kst("2027-03-04T09:00:00"));

        assertThat(streak(member)).containsExactly(2, "2027-03-03", "2027-03-04");
    }

    @Test
    @DisplayName("RULE-ATT-19: 마지막 출석일을 휴일로 넣었다 빼도 대상에서 빠지지 않고, 다음 출석이 이어져 문턱 이벤트를 냄")
    void restoresAfterLastDayHolidayRemoved() {
        TeamContext team = context(member, Role.TEAM_MEMBER);
        UUID org = UUID.fromString(orgId);
        LocalDate tuesday = LocalDate.parse("2027-03-02");
        attendance.record(team, kst("2027-03-01T09:00:00"));
        attendance.record(team, kst("2027-03-02T09:00:00"));

        insertHoliday(tuesday);
        recalculation.recalculate(org, tuesday);

        assertThat(streak(member)).containsExactly(1, "2027-03-01", "2027-03-01");

        jdbc.sql("DELETE FROM org_holiday").update();
        recalculation.recalculate(org, tuesday);

        assertThat(streak(member)).containsExactly(2, "2027-03-01", "2027-03-02");

        attendance.record(team, kst("2027-03-03T09:00:00"));

        assertThat(streak(member)).containsExactly(3, "2027-03-01", "2027-03-03");
        assertThat(events.stream(AttendanceStreakReached.class))
                .extracting(AttendanceStreakReached::threshold, reached -> reached.streakStart().toString(),
                        AttendanceStreakReached::workday)
                .containsExactly(tuple(3, "2027-03-01", LocalDate.parse("2027-03-03")));
    }

    @Test
    @DisplayName("RULE-ATT-14·21: 보관된 팀은 재계산하지 않고 캐시를 그대로 두며, 실패로 치지 않음")
    void skipsArchivedTeamOnRecalculation() throws Exception {
        TeamContext team = context(member, Role.TEAM_MEMBER);
        LocalDate wednesday = LocalDate.parse("2027-03-03");
        attendance.record(team, kst("2027-03-02T09:00:00"));
        attendance.record(team, kst("2027-03-04T09:00:00"));
        assertThat(perform(post("/api/orgs/" + orgId + "/teams/" + teamId + "/archive"), orgAdmin).getStatus())
                .isEqualTo(204);

        insertHoliday(wednesday);
        recalculation.recalculate(UUID.fromString(orgId), wednesday);

        assertThat(streak(member)).containsExactly(1, "2027-03-04", "2027-03-04");
        assertThat(events.stream(AttendanceStreakReached.class)).isEmpty();
    }

    @Test
    @DisplayName("RULE-ATT-21: 재계산과 출석 기록이 동시에 돌아도 연속 출석이 출석 기록과 맞음")
    void recalculatesConcurrentlyWithRecords() throws Exception {
        TeamContext team = context(member, Role.TEAM_MEMBER);
        UUID org = UUID.fromString(orgId);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int week = 0; week < 5; week++) {
                LocalDate monday = LocalDate.parse("2027-03-01").plusWeeks(week);
                LocalDate wednesday = monday.plusDays(2);
                LocalDate thursday = monday.plusDays(3);
                attendance.record(team, kst(monday + "T09:00:00"));
                attendance.record(team, kst(monday.plusDays(1) + "T09:00:00"));
                insertHoliday(wednesday);
                CountDownLatch start = new CountDownLatch(1);
                Future<?> recalculated = pool.submit(() -> {
                    start.await();
                    recalculation.recalculate(org, wednesday);
                    return null;
                });
                Future<Outcome> recorded = pool.submit(() -> {
                    start.await();
                    return attendance.record(team, kst(thursday + "T09:00:00"));
                });
                start.countDown();
                recalculated.get(30, TimeUnit.SECONDS);
                assertThat(recorded.get(30, TimeUnit.SECONDS)).isEqualTo(Outcome.RECORDED);

                assertThat(streak(member)).as("주 %d", week)
                        .containsExactly(3, monday.toString(), thursday.toString());
            }
        }
        finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("RULE-ATT-18·20: 앞 근무일 출석이 늦게 기록되어도 연속 출석이 이어지고, 새로 넘은 문턱 이벤트를 냄")
    void mergesLateRecord() {
        TeamContext team = context(member, Role.TEAM_MEMBER);

        attendance.record(team, kst("2027-03-02T00:00:01"));
        attendance.record(team, kst("2027-03-01T23:59:59"));
        assertThat(streak(member)).containsExactly(2, "2027-03-01", "2027-03-02");

        attendance.record(team, kst("2027-03-04T09:00:00"));
        attendance.record(team, kst("2027-03-03T23:59:59"));

        assertThat(streak(member)).containsExactly(4, "2027-03-01", "2027-03-04");
        assertThat(events.stream(AttendanceRecorded.class))
                .extracting(AttendanceRecorded::workday, AttendanceRecorded::streak,
                        recorded -> recorded.streakStart().toString())
                .containsExactly(tuple(LocalDate.parse("2027-03-02"), 1, "2027-03-02"),
                        tuple(LocalDate.parse("2027-03-01"), 1, "2027-03-01"),
                        tuple(LocalDate.parse("2027-03-04"), 1, "2027-03-04"),
                        tuple(LocalDate.parse("2027-03-03"), 3, "2027-03-01"));
        assertThat(events.stream(AttendanceStreakReached.class))
                .extracting(AttendanceStreakReached::threshold, reached -> reached.streakStart().toString(),
                        AttendanceStreakReached::workday)
                .containsExactly(tuple(3, "2027-03-01", LocalDate.parse("2027-03-03")));
    }

    private String path() {
        return "/api/teams/" + teamId + "/attendance";
    }

    private static void assumeSameDay(LocalDate before) {
        assumeTrue(before.equals(LocalDate.now(SEOUL)), "요청 사이에 조직 시간대 자정을 넘김");
    }

    private TeamContext context(UUID account, Role role) {
        return new TeamContext(UUID.fromString(teamId), UUID.fromString(orgId), account, role, false, false);
    }

    private static Instant kst(String localDateTime) {
        return LocalDateTime.parse(localDateTime).atZone(SEOUL).toInstant();
    }

    private static List<LocalDate> workdaysFrom(LocalDate from, int size) {
        List<LocalDate> days = new ArrayList<>();
        for (LocalDate day = from; days.size() < size; day = day.plusDays(1)) {
            if (day.getDayOfWeek() != DayOfWeek.SATURDAY && day.getDayOfWeek() != DayOfWeek.SUNDAY) {
                days.add(day);
            }
        }
        return days;
    }

    private List<Object> streak(UUID account) {
        return streak(teamId, account);
    }

    private List<Object> streak(String team, UUID account) {
        return jdbc.sql("SELECT current_streak, streak_start, last_workday FROM attendance_streak"
                        + " WHERE team_id = :team AND account_id = :account").param("team", team)
                .param("account", account.toString())
                .query((rs, rowNum) -> List.<Object>of(rs.getInt(1), rs.getDate(2).toLocalDate().toString(),
                        rs.getDate(3).toLocalDate().toString()))
                .single();
    }

    private int count(String table, UUID account) {
        return jdbc.sql("SELECT COUNT(*) FROM " + table + " WHERE account_id = :account")
                .param("account", account.toString()).query(Integer.class).single();
    }

    private void insertHoliday(LocalDate day) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        jdbc.sql("""
                        INSERT INTO org_holiday (id, org_id, day, name, created_by, created_at, updated_at, version)
                        VALUES (:id, :org, :day, '쉬는 날', NULL, :now, :now, 0)
                        """)
                .param("id", UUID.randomUUID().toString()).param("org", orgId).param("day", day).param("now", now)
                .update();
    }

    private void insertAttendance(UUID account, LocalDate day) {
        insertAttendance(teamId, account, day);
    }

    private void insertAttendance(String team, UUID account, LocalDate day) {
        jdbc.sql("""
                        INSERT INTO attendance (id, team_id, account_id, workday, checked_in_at)
                        VALUES (:id, :team, :account, :day, :now)
                        """)
                .param("id", UUID.randomUUID().toString()).param("team", team).param("account", account.toString())
                .param("day", day).param("now", LocalDateTime.now(ZoneOffset.UTC)).update();
    }

    private void insertStreak(UUID account, int current, LocalDate start, LocalDate last) {
        insertStreak(teamId, account, current, start, last);
    }

    private void insertStreak(String team, UUID account, int current, LocalDate start, LocalDate last) {
        jdbc.sql("""
                        INSERT INTO attendance_streak (id, team_id, account_id, current_streak, streak_start,
                            last_workday, updated_at)
                        VALUES (:id, :team, :account, :current, :start, :last, :now)
                        """)
                .param("id", UUID.randomUUID().toString()).param("team", team).param("account", account.toString())
                .param("current", current).param("start", start).param("last", last)
                .param("now", LocalDateTime.now(ZoneOffset.UTC)).update();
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

    private List<String> fields(MockHttpServletResponse response) throws Exception {
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(400);
        List<String> fields = new ArrayList<>();
        json(response).get("fields")
                .forEach(field -> fields.add(field.get("field").asString() + ":" + field.get("reason").asString()));
        return fields;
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
