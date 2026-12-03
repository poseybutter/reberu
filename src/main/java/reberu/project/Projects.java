package reberu.project;

import java.util.Optional;
import java.util.UUID;

public interface Projects {

    Optional<State> state(UUID teamId, UUID projectId);

    enum State {
        ACTIVE,
        ARCHIVED
    }

}
