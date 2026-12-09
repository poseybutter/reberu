package reberu.task.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import reberu.core.support.Owned;
import reberu.core.support.Owned.Ownership;

@Entity
@Owned(Ownership.TEAM)
@Table(name = "task_item")
public class TaskItem {

    public static final int CONTENT_MAX = 500;
    public static final int EFFORT_MIN = 1;
    public static final int EFFORT_MAX = 14_400;

    @Id
    private UUID id;

    @Column(name = "team_id", nullable = false, updatable = false)
    private UUID teamId;

    @Column(name = "task_id", nullable = false, updatable = false)
    private UUID taskId;

    @Column(nullable = false, updatable = false)
    private String content;

    @Column(name = "effort_minutes", nullable = false, updatable = false)
    private int effortMinutes;

    @Column(nullable = false, updatable = false)
    private boolean done;

    @Column(name = "sort_order", nullable = false, updatable = false)
    private int sortOrder;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    protected TaskItem() {
    }

    public static TaskItem create(UUID id, UUID teamId, UUID taskId, Line line, int sortOrder, Instant at) {
        TaskItem item = new TaskItem();
        item.id = id;
        item.teamId = teamId;
        item.taskId = taskId;
        item.content = line.content();
        item.effortMinutes = line.effortMinutes();
        item.done = line.done();
        item.sortOrder = sortOrder;
        item.createdAt = at;
        item.updatedAt = at;
        return item;
    }

    public void delete(Instant at) {
        this.deletedAt = at;
        this.updatedAt = at;
    }

    public Line line() {
        return new Line(content, effortMinutes, done);
    }

    public record Line(String content, int effortMinutes, boolean done) {
    }

}
