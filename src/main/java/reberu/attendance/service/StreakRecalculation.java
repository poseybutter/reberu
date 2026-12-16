package reberu.attendance.service;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionTemplate;
import reberu.attendance.entity.AttendanceStreak;
import reberu.attendance.repository.AttendanceStreakRepository;
import reberu.core.calendar.HolidaysChanged;
import reberu.core.event.DomainEventListener;
import reberu.core.tenancy.OrgTeams;

public class StreakRecalculation {

    private static final Logger log = LoggerFactory.getLogger(StreakRecalculation.class);

    private final OrgTeams teams;
    private final AttendanceStreakRepository streaks;
    private final StreakRebuilder rebuilder;
    private final TransactionTemplate perTeam;
    private final Clock clock;

    StreakRecalculation(OrgTeams teams, AttendanceStreakRepository streaks, StreakRebuilder rebuilder,
            TransactionTemplate perTeam, Clock clock) {
        this.teams = teams;
        this.streaks = streaks;
        this.rebuilder = rebuilder;
        this.perTeam = perTeam;
        this.clock = clock;
    }

    @DomainEventListener
    void on(HolidaysChanged event) {
        recalculate(event.orgId(), event.day());
    }

    public void recalculate(UUID orgId, LocalDate from) {
        List<UUID> failed = new ArrayList<>();
        for (UUID teamId : teams.teamIds(orgId)) {
            try {
                perTeam.executeWithoutResult(status -> recalculateTeam(orgId, teamId, from));
            }
            catch (RuntimeException failure) {
                log.error("연속 출석 재계산 실패: 조직 {}, 팀 {}", orgId, teamId, failure);
                failed.add(teamId);
            }
        }
        if (!failed.isEmpty()) {
            throw new IllegalStateException("연속 출석 재계산 실패: 조직 " + orgId + ", 팀 " + failed.size() + "개");
        }
    }

    private void recalculateTeam(UUID orgId, UUID teamId, LocalDate from) {
        Instant at = clock.instant();
        for (AttendanceStreak streak : streaks.findForUpdateSince(teamId, from)) {
            rebuilder.rebuild(orgId, teamId, streak.accountId(), streak, at);
        }
    }

}
