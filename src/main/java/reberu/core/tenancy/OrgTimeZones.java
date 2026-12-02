package reberu.core.tenancy;

import java.time.ZoneId;
import java.util.Optional;
import java.util.UUID;

public interface OrgTimeZones {

    Optional<ZoneId> find(UUID orgId);

}
