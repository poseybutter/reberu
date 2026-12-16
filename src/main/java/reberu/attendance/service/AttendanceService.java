package reberu.attendance.service;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.annotation.Transactional;
import reberu.attendance.AttendanceRecorded;
import reberu.attendance.AttendanceStreakReached;
import reberu.attendance.entity.Attendance;
import reberu.attendance.entity.AttendanceStreak;
import reberu.attendance.entity.OffdayVisit;
import reberu.attendance.repository.AttendanceRepository;
import reberu.attendance.repository.AttendanceStreakRepository;
import reberu.attendance.repository.OffdayVisitRepository;
import reberu.attendance.service.StreakRebuilder.Run;
import reberu.core.access.AccessLevel;
import reberu.core.access.AccessRecheck;
import reberu.core.access.TeamContext;
import reberu.core.calendar.Workdays;
import reberu.core.support.ErrorCode;
import reberu.core.support.FieldReason;
import reberu.core.support.FieldViolation;
import reberu.core.support.ReberuException;
import reberu.core.support.Uuids;
import reberu.core.tenancy.OrgTimeZones;
import reberu.core.tenancy.TeamLocks;

public class AttendanceService {

    public static final int BOARD_MAX_DAYS = 62;
    private static final int LOOKBACK_STEP_DAYS = 31;
    private static final int LOOKBACK_MAX_DAYS = 400;

    private final AttendanceRepository attendances;
    private final OffdayVisitRepository offdayVisits;
    private final AttendanceStreakRepository streaks;
    private final TeamLocks teamLocks;
    private final AccessRecheck recheck;
    private final Workdays workdays;
    private final OrgTimeZones timeZones;
    private final ApplicationEventPublisher events;
    private final AttendanceProperties properties;
    private final StreakRebuilder rebuilder;
    private final Clock clock;

    AttendanceService(AttendanceRepository attendances, OffdayVisitRepository offdayVisits,
            AttendanceStreakRepository streaks, TeamLocks teamLocks, AccessRecheck recheck, Workdays workdays,
            OrgTimeZones timeZones, ApplicationEventPublisher events, AttendanceProperties properties,
            StreakRebuilder rebuilder, Clock clock) {
        this.attendances = attendances;
        this.offdayVisits = offdayVisits;
        this.streaks = streaks;
        this.teamLocks = teamLocks;
        this.recheck = recheck;
        this.workdays = workdays;
        this.timeZones = timeZones;
        this.events = events;
        this.properties = properties;
        this.rebuilder = rebuilder;
        this.clock = clock;
    }

    @Transactional
    public Outcome record(TeamContext requested, Instant at) {
        teamLocks.lockActive(requested.orgId(), requested.teamId());
        TeamContext team = recheck.team(requested.orgId(), requested.teamId(), requested.accountId(),
                AccessLevel.TEAM_MEMBERSHIP);
        LocalDate day = LocalDate.ofInstant(at, zone(team.orgId()));
        if (!workdays.isWorkday(team.orgId(), day)) {
            if (!offdayVisits.existsByTeamIdAndAccountIdAndDay(team.teamId(), team.accountId(), day)) {
                offdayVisits.saveAndFlush(OffdayVisit.record(Uuids.v7(), team.teamId(), team.accountId(), day, at));
            }
            return Outcome.OFFDAY;
        }
        if (attendances.existsByTeamIdAndAccountIdAndWorkday(team.teamId(), team.accountId(), day)) {
            return Outcome.ALREADY_RECORDED;
        }
        attendances.saveAndFlush(Attendance.record(Uuids.v7(), team.teamId(), team.accountId(), day, at));
        Optional<AttendanceStreak> found = streaks.findForUpdate(team.teamId(), team.accountId());
        if (found.isEmpty() || day.isBefore(found.get().lastWorkday())) {
            Run run = rebuilder.runUntil(team.orgId(), team.teamId(), team.accountId(), day);
            events.publishEvent(new AttendanceRecorded(team.orgId(), team.teamId(), team.accountId(), day, at,
                    run.length(), run.start()));
            rebuilder.rebuild(team.orgId(), team.teamId(), team.accountId(), found.orElse(null), at);
            return Outcome.RECORDED;
        }
        AttendanceStreak streak = found.get();
        streak.extend(previousWorkday(team.orgId(), day), day, at);
        streaks.saveAndFlush(streak);
        events.publishEvent(new AttendanceRecorded(team.orgId(), team.teamId(), team.accountId(), day, at,
                streak.currentStreak(), streak.streakStart()));
        if (properties.streakThresholds().contains(streak.currentStreak())) {
            events.publishEvent(new AttendanceStreakReached(team.orgId(), team.teamId(), team.accountId(),
                    streak.streakStart(), streak.currentStreak(), day));
        }
        return Outcome.RECORDED;
    }

    @Transactional(readOnly = true)
    public Board board(TeamContext team, LocalDate from, LocalDate to) {
        LocalDate today = today(team.orgId());
        if (from == null && to == null) {
            from = today.withDayOfMonth(1);
            to = from.plusMonths(1).minusDays(1);
        }
        else if (from == null || to == null) {
            throw new ReberuException(ErrorCode.INVALID_REQUEST,
                    List.of(new FieldViolation(from == null ? "from" : "to", FieldReason.REQUIRED)));
        }
        if (from.isAfter(to) || ChronoUnit.DAYS.between(from, to) >= BOARD_MAX_DAYS) {
            throw new ReberuException(ErrorCode.INVALID_REQUEST,
                    List.of(new FieldViolation("to", FieldReason.NOT_ALLOWED_VALUE)));
        }
        Set<LocalDate> working = new HashSet<>(workdays.workdaysBetween(team.orgId(), from, to));
        Map<LocalDate, Instant> attended = new HashMap<>();
        for (Attendance attendance : attendances.findByTeamIdAndAccountIdAndWorkdayBetweenOrderByWorkday(
                team.teamId(), team.accountId(), from, to)) {
            attended.put(attendance.workday(), attendance.checkedInAt());
        }
        List<Day> days = new ArrayList<>();
        for (LocalDate day = from; !day.isAfter(to); day = day.plusDays(1)) {
            days.add(day(day, working.contains(day), attended.get(day)));
        }
        Day todayView = day(today, workdays.isWorkday(team.orgId(), today), attendances
                .findByTeamIdAndAccountIdAndWorkdayBetweenOrderByWorkday(team.teamId(), team.accountId(), today, today)
                .stream().findFirst().map(Attendance::checkedInAt).orElse(null));
        return new Board(from, to, todayView, streak(team, today), days);
    }

    private Streak streak(TeamContext team, LocalDate today) {
        Optional<AttendanceStreak> found = streaks.findByTeamIdAndAccountId(team.teamId(), team.accountId());
        if (found.isEmpty()) {
            return new Streak(0, null);
        }
        AttendanceStreak streak = found.get();
        LocalDate last = streak.lastWorkday();
        if (last.equals(today) || last.equals(previousWorkday(team.orgId(), today))) {
            return new Streak(streak.currentStreak(), streak.streakStart());
        }
        return new Streak(0, null);
    }

    private LocalDate previousWorkday(UUID orgId, LocalDate day) {
        for (int back = 0; back < LOOKBACK_MAX_DAYS; back += LOOKBACK_STEP_DAYS) {
            LocalDate to = day.minusDays(back + 1L);
            List<LocalDate> found = workdays.workdaysBetween(orgId, to.minusDays(LOOKBACK_STEP_DAYS - 1L), to);
            if (!found.isEmpty()) {
                return found.get(found.size() - 1);
            }
        }
        return null;
    }

    private LocalDate today(UUID orgId) {
        return LocalDate.ofInstant(clock.instant(), zone(orgId));
    }

    public ZoneId zone(UUID orgId) {
        return timeZones.find(orgId).orElseThrow(() -> new ReberuException(ErrorCode.NOT_FOUND));
    }

    private static Day day(LocalDate day, boolean workday, Instant checkedInAt) {
        return new Day(day, workday, checkedInAt != null, checkedInAt);
    }

    public enum Outcome {
        RECORDED,
        ALREADY_RECORDED,
        OFFDAY
    }

    public record Board(LocalDate from, LocalDate to, Day today, Streak streak, List<Day> days) {
    }

    public record Day(LocalDate day, boolean workday, boolean attended, Instant checkedInAt) {
    }

    public record Streak(int current, LocalDate start) {
    }

}
