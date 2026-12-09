package reberu.core.access;

import java.util.UUID;

public interface AccessRecheck {

    OrgContext org(UUID orgId, UUID accountId, AccessLevel level);

    TeamContext team(UUID orgId, UUID teamId, UUID accountId, AccessLevel level);

}
