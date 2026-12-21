package reberu.task;

import java.util.UUID;
import reberu.core.event.TeamScoped;

public record TaskDeleted(UUID orgId, UUID teamId, UUID taskId, int version) implements TeamScoped {
}
