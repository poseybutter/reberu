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
@Table(name = "attendance")
public class Attendance {

    @Id
    private UUID id;

    @Column(name = "team_id", nullable = false, updatable = false)
    private UUID teamId;

    @Column(name = "account_id", nullable = false, updatable = false)
    private UUID accountId;

    @Column(nullable = false, updatable = false)
    private LocalDate workday;

    @Column(name = "checked_in_at", nullable = false, updatable = false)
    private Instant checkedInAt;

    protected Attendance() {
    }

    public static Attendance record(UUID id, UUID teamId, UUID accountId, LocalDate workday, Instant at) {
        Attendance attendance = new Attendance();
        attendance.id = id;
        attendance.teamId = teamId;
        attendance.accountId = accountId;
        attendance.workday = workday;
        attendance.checkedInAt = at;
        return attendance;
    }

    public LocalDate workday() {
        return workday;
    }

    public Instant checkedInAt() {
        return checkedInAt;
    }

}
