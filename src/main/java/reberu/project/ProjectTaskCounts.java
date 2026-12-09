package reberu.project;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

public interface ProjectTaskCounts {

    Map<UUID, Integer> counts(UUID teamId, Collection<UUID> projectIds);

}
