package reberu.project.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import reberu.core.support.Owned;
import reberu.core.support.Owned.Ownership;
import reberu.project.Projects.State;

@Entity
@Owned(Ownership.TEAM)
@Table(name = "project")
public class Project {

    public static final int NAME_MAX = 40;
    public static final int DESCRIPTION_MAX = 1000;

    @Id
    private UUID id;

    @Column(name = "team_id", nullable = false, updatable = false)
    private UUID teamId;

    @Column(nullable = false)
    private String name;

    private String description;

    @Column(name = "lead_id")
    private UUID leadId;

    @Column(name = "start_date")
    private LocalDate startDate;

    @Column(name = "end_date")
    private LocalDate endDate;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private State state;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(nullable = false)
    private int version;

    protected Project() {
    }

    public static Project create(UUID id, UUID teamId, Details details, Instant at) {
        Project project = new Project();
        project.id = id;
        project.teamId = teamId;
        project.state = State.ACTIVE;
        project.createdAt = at;
        project.apply(details, at);
        return project;
    }

    public void change(Details details, Instant at) {
        apply(details, at);
    }

    public void archive(Instant at) {
        this.state = State.ARCHIVED;
        this.updatedAt = at;
    }

    public void restore(Instant at) {
        this.state = State.ACTIVE;
        this.updatedAt = at;
    }

    private void apply(Details details, Instant at) {
        this.name = details.name();
        this.description = details.description();
        this.leadId = details.leadId();
        this.startDate = details.startDate();
        this.endDate = details.endDate();
        this.updatedAt = at;
    }

    public Details details() {
        return new Details(name, description, leadId, startDate, endDate);
    }

    public UUID id() {
        return id;
    }

    public UUID teamId() {
        return teamId;
    }

    public String name() {
        return name;
    }

    public String description() {
        return description;
    }

    public UUID leadId() {
        return leadId;
    }

    public LocalDate startDate() {
        return startDate;
    }

    public LocalDate endDate() {
        return endDate;
    }

    public State state() {
        return state;
    }

    public int version() {
        return version;
    }

    public record Details(String name, String description, UUID leadId, LocalDate startDate, LocalDate endDate) {
    }

}
