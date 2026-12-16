package reberu.attendance.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import reberu.core.access.MembershipDirectory.Role;
import reberu.core.access.TeamContext;
import reberu.core.support.ErrorCode;
import reberu.core.support.ReberuException;

class AttendanceVisitsTest {

    private static final TeamContext TEAM = new TeamContext(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
            Role.TEAM_MEMBER, false, false);

    @Test
    @DisplayName("RULE-ATT-15: 기록이 실패하면 예외를 밖으로 내지 않고 캐시하지 않아 다음 방문에서 다시 시도")
    void swallowsFailureWithoutCaching() {
        FakeAttendance attendance = new FakeAttendance(new IllegalStateException("기록 실패 확인"));
        AttendanceVisits visits = new AttendanceVisits(attendance);

        assertThatCode(() -> visits.visited(TEAM, Instant.parse("2027-03-02T01:00:00Z")))
                .doesNotThrowAnyException();
        visits.visited(TEAM, Instant.parse("2027-03-02T01:00:01Z"));

        assertThat(attendance.recorded).hasSize(2);
    }

    @Test
    @DisplayName("RULE-ATT-06·13: 캐시는 기록한 조직 시간대 날짜 안에서만 생략, 늦게 끝난 전날 방문과 다음 날 방문은 기록으로 보냄")
    void cachesOnlyTheRecordedDay() {
        FakeAttendance attendance = new FakeAttendance(null);
        AttendanceVisits visits = new AttendanceVisits(attendance);
        Instant tuesday = Instant.parse("2027-03-01T15:00:01Z");
        Instant mondayLate = Instant.parse("2027-03-01T14:59:59Z");

        visits.visited(TEAM, tuesday);
        visits.visited(TEAM, tuesday.plusSeconds(3600));
        visits.visited(TEAM, mondayLate);
        visits.visited(TEAM, Instant.parse("2027-03-02T15:00:00Z"));

        assertThat(attendance.recorded).containsExactly(tuesday, mondayLate, Instant.parse("2027-03-02T15:00:00Z"));
    }

    @Test
    @DisplayName("RULE-ATT-15: 상태·멤버십으로 건너뛰면 1분 동안 다시 시도하지 않음, 팀 역할 없으면 기록하지 않음")
    void skipsForAMinute() {
        FakeAttendance attendance = new FakeAttendance(new ReberuException(ErrorCode.READ_ONLY));
        AttendanceVisits visits = new AttendanceVisits(attendance);
        Instant at = Instant.parse("2027-03-02T01:00:00Z");

        visits.visited(TEAM, at);
        visits.visited(TEAM, at.plusSeconds(AttendanceVisits.SKIP_SECONDS - 1));
        visits.visited(TEAM, at.plusSeconds(AttendanceVisits.SKIP_SECONDS));
        visits.visited(new TeamContext(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), null, true, false), at);

        assertThat(attendance.recorded).containsExactly(at, at.plusSeconds(AttendanceVisits.SKIP_SECONDS));
    }

    private static final class FakeAttendance extends AttendanceService {

        private final RuntimeException failure;
        private final List<Instant> recorded = new ArrayList<>();

        FakeAttendance(RuntimeException failure) {
            super(null, null, null, null, null, null, null, null, null, null, null);
            this.failure = failure;
        }

        @Override
        public Outcome record(TeamContext team, Instant at) {
            recorded.add(at);
            if (failure != null) {
                throw failure;
            }
            return Outcome.RECORDED;
        }

        @Override
        public ZoneId zone(UUID orgId) {
            return ZoneId.of("Asia/Seoul");
        }

    }

}
