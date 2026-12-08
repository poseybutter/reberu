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
@Table(name = "task_label_link")
public class TaskLabelLink {

    @Id
    private UUID id;

    @Column(name = "team_id", nullable = false, updatable = false)
    private UUID teamId;

    @Column(name = "task_id", nullable = false, updatable = false)
    private UUID taskId;

    @Column(name = "label_id", nullable = false, updatable = false)
    private UUID labelId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected TaskLabelLink() {
    }

    public static TaskLabelLink create(UUID id, UUID teamId, UUID taskId, UUID labelId, Instant at) {
        TaskLabelLink link = new TaskLabelLink();
        link.id = id;
        link.teamId = teamId;
        link.taskId = taskId;
        link.labelId = labelId;
        link.createdAt = at;
        return link;
    }

    public UUID labelId() {
        return labelId;
    }

}
