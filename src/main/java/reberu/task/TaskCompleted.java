package reberu.task;

import java.util.UUID;
import reberu.core.event.TeamScoped;

public record TaskCompleted(UUID orgId, UUID teamId, UUID taskId, UUID assigneeId, TaskPriority priority,
        int version) implements TeamScoped {
}
