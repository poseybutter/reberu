package reberu.attendance.service;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import reberu.attendance.AttendanceStreakReached;
import reberu.attendance.entity.Attendance;
import reberu.attendance.entity.AttendanceStreak;
import reberu.attendance.repository.AttendanceRepository;
import reberu.attendance.repository.AttendanceStreakRepository;
import reberu.core.calendar.Workdays;
import reberu.core.support.Uuids;

class StreakRebuilder {

    static final int WINDOW_DAYS = 92;

    private final AttendanceRepository attendances;
    private final AttendanceStreakRepository streaks;
    private final Workdays workdays;
    private final ApplicationEventPublisher events;
    private final AttendanceProperties properties;

    StreakRebuilder(AttendanceRepository attendances, AttendanceStreakRepository streaks, Workdays workdays,
            ApplicationEventPublisher events, AttendanceProperties properties) {
        this.attendances = attendances;
        this.streaks = streaks;
        this.workdays = workdays;
        this.events = events;
        this.properties = properties;
    }

    Run runUntil(UUID orgId, UUID teamId, UUID accountId, LocalDate until) {
        Optional<Attendance> earliest = attendances.findFirstByTeamIdAndAccountIdOrderByWorkdayAsc(teamId, accountId);
        if (earliest.isEmpty() || earliest.get().workday().isAfter(until)) {
            return new Run(List.of());
        }
        LocalDate floor = earliest.get().workday();
        List<LocalDate> descending = new ArrayList<>();
        for (LocalDate end = until; !end.isBefore(floor); ) {
            LocalDate start = end.minusDays(WINDOW_DAYS - 1L);
            if (start.isBefore(floor)) {
                start = floor;
            }
            Set<LocalDate> attended = new HashSet<>();
            for (Attendance attendance : attendances.findByTeamIdAndAccountIdAndWorkdayBetweenOrderByWorkday(teamId,
                    accountId, start, end)) {
                attended.add(attendance.workday());
            }
            List<LocalDate> working = workdays.workdaysBetween(orgId, start, end);
            for (int i = working.size() - 1; i >= 0; i--) {
                LocalDate day = working.get(i);
                if (attended.contains(day)) {
                    descending.add(day);
                }
                else if (!descending.isEmpty()) {
                    return Run.of(descending);
                }
            }
            end = start.minusDays(1);
        }
        return Run.of(descending);
    }

    void rebuild(UUID orgId, UUID teamId, UUID accountId, AttendanceStreak existing, Instant at) {
        Run run = attendances.findFirstByTeamIdAndAccountIdOrderByWorkdayDesc(teamId, accountId)
                .map(latest -> runUntil(orgId, teamId, accountId, latest.workday()))
                .orElse(new Run(List.of()));
        if (run.isEmpty()) {
            if (existing != null) {
                streaks.delete(existing);
            }
            return;
        }
        int beforeCount = 0;
        LocalDate beforeStart = null;
        AttendanceStreak streak = existing;
        if (streak == null) {
            streak = AttendanceStreak.start(Uuids.v7(), teamId, accountId, run.start(), at);
        }
        else {
            beforeCount = streak.currentStreak();
            beforeStart = streak.streakStart();
        }
        if (streak.replace(run.length(), run.start(), run.last(), at) || existing == null) {
            streaks.saveAndFlush(streak);
        }
        for (int threshold : properties.streakThresholds()) {
            if (threshold > run.length()) {
                break;
            }
            if (run.start().equals(beforeStart) && threshold <= beforeCount) {
                continue;
            }
            events.publishEvent(new AttendanceStreakReached(orgId, teamId, accountId, run.start(), threshold,
                    run.days().get(threshold - 1)));
        }
    }

    record Run(List<LocalDate> days) {

        Run {
            days = List.copyOf(days);
        }

        static Run of(List<LocalDate> descending) {
            List<LocalDate> ascending = new ArrayList<>(descending);
            Collections.reverse(ascending);
            return new Run(ascending);
        }

        boolean isEmpty() {
            return days.isEmpty();
        }

        int length() {
            return days.size();
        }

        LocalDate start() {
            return days.get(0);
        }

        LocalDate last() {
            return days.get(days.size() - 1);
        }

    }

}
