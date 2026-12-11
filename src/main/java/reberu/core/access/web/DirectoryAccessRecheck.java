package reberu.core.access.web;

import java.util.UUID;
import reberu.core.access.AccessLevel;
import reberu.core.access.AccessRecheck;
import reberu.core.access.OrgContext;
import reberu.core.access.TeamContext;

class DirectoryAccessRecheck implements AccessRecheck {

    private final AccessDecider decider;

    DirectoryAccessRecheck(AccessDecider decider) {
        this.decider = decider;
    }

    @Override
    public OrgContext org(UUID orgId, UUID accountId, AccessLevel level) {
        if (level.scope() != AccessLevel.Scope.ORG) {
            throw new IllegalArgumentException("조직 권한 수준 아님: " + level);
        }
        return decider.recheckOrg(orgId, accountId, level);
    }

    @Override
    public TeamContext team(UUID orgId, UUID teamId, UUID accountId, AccessLevel level) {
        if (level.scope() != AccessLevel.Scope.TEAM) {
            throw new IllegalArgumentException("팀 권한 수준 아님: " + level);
        }
        return decider.recheckTeam(orgId, teamId, accountId, level);
    }

}
