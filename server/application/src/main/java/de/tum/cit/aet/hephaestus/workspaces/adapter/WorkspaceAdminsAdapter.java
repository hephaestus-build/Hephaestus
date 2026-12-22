package de.tum.cit.aet.hephaestus.workspaces.adapter;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountRoleHold;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipRepository;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceAdmins;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class WorkspaceAdminsAdapter implements WorkspaceAdmins {
    private final AccountRoleHold accounts;
    private final MembershipRepository memberships;
    private final WorkspaceRepository workspaces;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean hold(long workspaceId, long accountId) {
        return switch (accounts.hold(accountId)) {
            case NOT_ACTIVE -> false;
            case USER -> memberships.isAdministrator(workspaceId, accountId);
            case INSTANCE_ADMIN ->
                memberships.isAdministrator(workspaceId, accountId)
                        || workspaces
                                .findById(workspaceId)
                                .filter(workspace -> !workspace.isPersonal())
                                .isPresent();
        };
    }
}
