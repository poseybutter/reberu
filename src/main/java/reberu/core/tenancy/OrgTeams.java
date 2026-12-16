package reberu.core.tenancy;

import java.util.List;
import java.util.UUID;

public interface OrgTeams {

    List<UUID> teamIds(UUID orgId);

}
