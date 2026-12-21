package reberu.todo;

import java.time.LocalDate;
import java.util.UUID;
import reberu.core.event.TeamScoped;

public record TodoChecked(UUID orgId, UUID teamId, UUID todoId, UUID accountId, LocalDate doneOn,
        int version) implements TeamScoped {
}
