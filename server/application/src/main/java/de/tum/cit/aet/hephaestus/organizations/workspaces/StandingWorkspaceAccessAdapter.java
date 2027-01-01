package de.tum.cit.aet.hephaestus.organizations.workspaces;

import de.tum.cit.aet.hephaestus.accounts.identities.people.People;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceElevationContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.StandingWorkspaceAccess;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
@RequiredArgsConstructor
class StandingWorkspaceAccessAdapter implements StandingWorkspaceAccess {

    private final People instanceRoles;
    private final WorkspaceRepository workspaces;
    private final MembershipRepository memberships;

    @Override
    public boolean mayAdminister(long workspaceId, long accountId) {
        return holds(workspaceId, accountId, WorkspaceRole.ADMIN);
    }

    @Override
    public boolean isMember(long workspaceId, long accountId) {
        return holds(workspaceId, accountId, WorkspaceRole.MEMBER);
    }

    private boolean holds(long workspaceId, long accountId, WorkspaceRole required) {
        if (workspaces.findById(workspaceId).filter(WorkspaceAdmission::serves).isEmpty()) return false;
        var grant = WorkspaceElevationContext.grant(workspaceId);
        if (grant.isPresent()) {
            return required == WorkspaceRole.ADMIN
                    && memberships
                            .currentEmergencyAccess(workspaceId, accountId)
                            .equals(grant);
        }
        if (instanceRoles.activeInstanceAdmin(accountId).isEmpty()) return false;

        Set<WorkspaceRole> roles = memberships
                .findByWorkspace_IdAndId_AccountId(workspaceId, accountId)
                .flatMap(WorkspaceAdmission::roleOf)
                .map(Set::of)
                .orElseGet(Set::of);
        return WorkspaceAdmission.grants(roles, required);
    }
}
