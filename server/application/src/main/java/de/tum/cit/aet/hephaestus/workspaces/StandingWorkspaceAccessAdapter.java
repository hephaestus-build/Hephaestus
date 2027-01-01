package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.accounts.people.People;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceElevationContext;
import de.tum.cit.aet.hephaestus.workspaces.spi.StandingWorkspaceAccess;
import java.util.Optional;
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
        var grant = WorkspaceElevationContext.grant(workspaceId);
        if (grant.isPresent()) {
            return required == WorkspaceRole.ADMIN
                    && memberships
                            .currentEmergencyAccess(workspaceId, accountId)
                            .equals(grant);
        }
        Optional<Boolean> activeInstanceAdmin = instanceRoles.activeInstanceAdmin(accountId);
        Optional<Workspace> workspace = workspaces.findById(workspaceId).filter(WorkspaceAdmission::serves);
        if (activeInstanceAdmin.isEmpty() || workspace.isEmpty()) return false;

        Set<WorkspaceRole> roles = memberships
                .findByWorkspace_IdAndId_AccountId(workspaceId, accountId)
                .flatMap(WorkspaceAdmission::roleOf)
                .map(Set::of)
                .orElseGet(Set::of);
        return WorkspaceAdmission.grants(roles, required);
    }
}
