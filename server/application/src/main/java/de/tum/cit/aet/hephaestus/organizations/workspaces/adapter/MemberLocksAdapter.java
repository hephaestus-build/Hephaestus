package de.tum.cit.aet.hephaestus.organizations.workspaces.adapter;

import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountRoleHold;
import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountRoleHold.HeldRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceElevationContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.MemberLocks;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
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
        var grant = WorkspaceElevationContext.grant(workspaceId);
        if (grant.isPresent()) {
            return memberships.holdEmergencyAccess(workspaceId, accountId).equals(grant)
                    && workspaces
                            .findById(workspaceId)
                            .filter(team -> !team.isPersonal())
                            .isPresent();
        }
        var role = accounts.hold(accountId);
        if (role == HeldRole.NOT_ACTIVE) return false;
        return memberships.isAdministrator(workspaceId, accountId);
    }
}
