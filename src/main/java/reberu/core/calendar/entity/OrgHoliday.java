package reberu.core.calendar.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import reberu.core.support.Owned;
import reberu.core.support.Owned.Ownership;

@Entity
@Owned(Ownership.ORG)
@Table(name = "org_holiday")
public class OrgHoliday {

    @Id
    private UUID id;

    @Column(name = "org_id", nullable = false, updatable = false)
    private UUID orgId;

    @Column(nullable = false, updatable = false)
    private LocalDate day;

    @Column(nullable = false)
    private String name;

    @Column(name = "created_by", updatable = false)
    private UUID createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(nullable = false)
    private int version;

    protected OrgHoliday() {
    }

    public static OrgHoliday create(UUID id, UUID orgId, LocalDate day, String name, UUID createdBy, Instant at) {
        OrgHoliday holiday = new OrgHoliday();
        holiday.id = id;
        holiday.orgId = orgId;
        holiday.day = day;
        holiday.name = name;
        holiday.createdBy = createdBy;
        holiday.createdAt = at;
        holiday.updatedAt = at;
        return holiday;
    }

    public void rename(String name, Instant at) {
        this.name = name;
        this.updatedAt = at;
    }

    public UUID id() {
        return id;
    }

    public LocalDate day() {
        return day;
    }

    public String name() {
        return name;
    }

    public UUID createdBy() {
        return createdBy;
    }

    public int version() {
        return version;
    }

}
