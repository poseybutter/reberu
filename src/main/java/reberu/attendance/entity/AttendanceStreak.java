package reberu.attendance.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import reberu.core.support.Owned;
import reberu.core.support.Owned.Ownership;

@Entity
@Owned(Ownership.TEAM)
@Table(name = "attendance_streak")
public class AttendanceStreak {

    @Id
    private UUID id;

    @Column(name = "team_id", nullable = false, updatable = false)
    private UUID teamId;

    @Column(name = "account_id", nullable = false, updatable = false)
    private UUID accountId;

    @Column(name = "current_streak", nullable = false)
    private int currentStreak;

    @Column(name = "streak_start", nullable = false)
    private LocalDate streakStart;

    @Column(name = "last_workday", nullable = false)
    private LocalDate lastWorkday;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected AttendanceStreak() {
    }

    public static AttendanceStreak start(UUID id, UUID teamId, UUID accountId, LocalDate workday, Instant at) {
        AttendanceStreak streak = new AttendanceStreak();
        streak.id = id;
        streak.teamId = teamId;
        streak.accountId = accountId;
        streak.currentStreak = 1;
        streak.streakStart = workday;
        streak.lastWorkday = workday;
        streak.updatedAt = at;
        return streak;
    }

    public void extend(LocalDate previousWorkday, LocalDate workday, Instant at) {
        if (lastWorkday.equals(previousWorkday)) {
            currentStreak++;
        }
        else {
            currentStreak = 1;
            streakStart = workday;
        }
        lastWorkday = workday;
        updatedAt = at;
    }

    public boolean replace(int current, LocalDate start, LocalDate last, Instant at) {
        if (currentStreak == current && streakStart.equals(start) && lastWorkday.equals(last)) {
            return false;
        }
        currentStreak = current;
        streakStart = start;
        lastWorkday = last;
        updatedAt = at;
        return true;
    }

    public UUID teamId() {
        return teamId;
    }

    public UUID accountId() {
        return accountId;
    }

    public int currentStreak() {
        return currentStreak;
    }

    public LocalDate streakStart() {
        return streakStart;
    }

    public LocalDate lastWorkday() {
        return lastWorkday;
    }

}
