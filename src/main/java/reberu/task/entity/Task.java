package reberu.task.entity;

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
import reberu.task.TaskPriority;
import reberu.task.TaskState;

@Entity
@Owned(Ownership.TEAM)
@Table(name = "task")
public class Task {

    public static final int TITLE_MAX = 200;
    public static final int DESCRIPTION_MAX = 20_000;

    @Id
    private UUID id;

    @Column(name = "team_id", nullable = false, updatable = false)
    private UUID teamId;

    @Column(name = "project_id", nullable = false)
    private UUID projectId;

    @Column(nullable = false)
    private String title;

    private String description;

    @Column(name = "assignee_id")
    private UUID assigneeId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private TaskPriority priority;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private TaskState state;

    @Column(name = "start_date", nullable = false)
    private LocalDate startDate;

    @Column(name = "due_date", nullable = false)
    private LocalDate dueDate;

    @Column(nullable = false)
    private boolean important;

    @Column(name = "in_report", nullable = false)
    private boolean inReport;

    @Column(name = "done_at")
    private Instant doneAt;

    @Column(name = "created_by", nullable = false, updatable = false)
    private UUID createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    @Version
    @Column(nullable = false)
    private int version;

    protected Task() {
    }

    public static Task create(UUID id, UUID teamId, UUID createdBy, Details details, Instant at) {
        Task task = new Task();
        task.id = id;
        task.teamId = teamId;
        task.createdBy = createdBy;
        task.state = TaskState.TODO;
        task.createdAt = at;
        task.apply(details, at);
        return task;
    }

    public void change(Details details, Instant at) {
        apply(details, at);
    }

    public boolean moveTo(TaskState next, Instant at) {
        if (state == next) {
            return false;
        }
        this.state = next;
        this.doneAt = next == TaskState.DONE ? at : null;
        this.updatedAt = at;
        return true;
    }

    public void delete(Instant at) {
        this.deletedAt = at;
        this.updatedAt = at;
    }

    private void apply(Details details, Instant at) {
        this.title = details.title();
        this.description = details.description();
        this.projectId = details.projectId();
        this.assigneeId = details.assigneeId();
        this.priority = details.priority();
        this.startDate = details.startDate();
        this.dueDate = details.dueDate();
        this.important = details.important();
        this.inReport = details.inReport();
        this.updatedAt = at;
    }

    public Details details() {
        return new Details(title, description, projectId, assigneeId, priority, startDate, dueDate, important,
                inReport);
    }

    public UUID id() {
        return id;
    }

    public UUID teamId() {
        return teamId;
    }

    public String title() {
        return title;
    }

    public String description() {
        return description;
    }

    public UUID projectId() {
        return projectId;
    }

    public UUID assigneeId() {
        return assigneeId;
    }

    public TaskPriority priority() {
        return priority;
    }

    public TaskState state() {
        return state;
    }

    public LocalDate startDate() {
        return startDate;
    }

    public LocalDate dueDate() {
        return dueDate;
    }

    public boolean important() {
        return important;
    }

    public boolean inReport() {
        return inReport;
    }

    public Instant doneAt() {
        return doneAt;
    }

    public int version() {
        return version;
    }

    public record Details(String title, String description, UUID projectId, UUID assigneeId, TaskPriority priority,
            LocalDate startDate, LocalDate dueDate, boolean important, boolean inReport) {
    }

}
