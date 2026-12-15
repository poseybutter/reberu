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
@Table(name = "attendance_offday_visit")
public class OffdayVisit {

    @Id
    private UUID id;

    @Column(name = "team_id", nullable = false, updatable = false)
    private UUID teamId;

    @Column(name = "account_id", nullable = false, updatable = false)
    private UUID accountId;

    @Column(nullable = false, updatable = false)
    private LocalDate day;

    @Column(name = "first_visit_at", nullable = false, updatable = false)
    private Instant firstVisitAt;

    protected OffdayVisit() {
    }

    public static OffdayVisit record(UUID id, UUID teamId, UUID accountId, LocalDate day, Instant at) {
        OffdayVisit visit = new OffdayVisit();
        visit.id = id;
        visit.teamId = teamId;
        visit.accountId = accountId;
        visit.day = day;
        visit.firstVisitAt = at;
        return visit;
    }

}
