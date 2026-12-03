package reberu.core.tenancy;

import java.util.UUID;

public interface TeamLocks {

    void lockActive(UUID orgId, UUID teamId);

}
