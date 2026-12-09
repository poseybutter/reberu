package reberu.project;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public interface Projects {

    Optional<State> state(UUID teamId, UUID projectId);

    Map<UUID, String> names(UUID teamId, Collection<UUID> projectIds);

    enum State {
        ACTIVE,
        ARCHIVED
    }

}
