package de.tum.cit.aet.hephaestus.workspaces.adapter;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountRoleHold;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountRoleHold.HeldRole;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipRepository;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.contract.MemberLocks;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class MemberLocksAdapter implements MemberLocks {
    private final AccountRoleHold accounts;
    private final MembershipRepository memberships;
    private final WorkspaceRepository workspaces;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean holdAdmin(long workspaceId, long accountId) {
        var role = accounts.hold(accountId);
        if (role == HeldRole.NOT_ACTIVE) return false;
        if (memberships.isAdministrator(workspaceId, accountId)) return true;
        return role == HeldRole.INSTANCE_ADMIN
                && memberships.holdEmergencyAccess(workspaceId, accountId).isPresent()
                && workspaces
                        .findById(workspaceId)
                        .filter(workspace -> !workspace.isPersonal())
                        .isPresent();
    }
}
