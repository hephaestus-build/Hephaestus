package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.InstanceRoleQuery;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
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

    private final InstanceRoleQuery instanceRoles;
    private final WorkspaceRepository workspaces;
    private final MembershipRepository memberships;

    @Override
    public boolean mayAdminister(long workspaceId, long accountId) {
        Optional<Boolean> activeInstanceAdmin = instanceRoles.activeInstanceAdmin(accountId);
        Optional<Workspace> workspace = workspaces.findById(workspaceId).filter(WorkspaceAdmission::serves);
        if (activeInstanceAdmin.isEmpty() || workspace.isEmpty()) return false;

        boolean instanceAdmin = activeInstanceAdmin.get();
        Set<WorkspaceRole> roles = memberships
                .findByWorkspace_IdAndId_AccountId(workspaceId, accountId)
                .flatMap(WorkspaceAdmission::roleOf)
                .map(Set::of)
                .orElseGet(() -> WorkspaceAdmission.elevatedRoles(workspace.get(), instanceAdmin));
        return WorkspaceAdmission.grants(roles, instanceAdmin, WorkspaceRole.ADMIN);
    }
}
