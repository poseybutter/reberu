package reberu.progression;

import java.util.UUID;
import reberu.core.event.TeamScoped;

public record LevelUp(UUID orgId, UUID teamId, UUID accountId, int previousLevel, int level) implements TeamScoped {
}
