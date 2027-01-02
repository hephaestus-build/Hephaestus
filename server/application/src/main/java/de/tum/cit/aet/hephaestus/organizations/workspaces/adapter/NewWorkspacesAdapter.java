package de.tum.cit.aet.hephaestus.organizations.workspaces.adapter;

import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountRoleHold;
import de.tum.cit.aet.hephaestus.accounts.signin.spi.AdminPasskeyAccess;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceProperties;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.NewWorkspaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.AccessForbiddenException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class NewWorkspacesAdapter implements NewWorkspaces {
    private final WorkspaceService creation;
    private final WorkspaceProperties settings;
    private final AdminPasskeyAccess passkeyAccess;
    private final Removals removals;
    private final AccountRoleHold roles;

    @Override
    public void requireCreationPasskey() {
        boolean adminOnly = settings.creationPolicy() == WorkspaceProperties.CreationPolicy.ADMIN_ONLY;
        passkeyAccess.requireWorkspaceAdmin(false, adminOnly, true);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public long createForPerson(String slug, String name, long owner) {
        if (!removals.holdForAccount(owner, Removals.AccountWrite.RECORD)) {
            throw new AccessForbiddenException("This account cannot create a workspace. Sign in again.");
        }
        if (settings.creationPolicy() == WorkspaceProperties.CreationPolicy.ADMIN_ONLY
                && !roles.holdOrganizationAdmin(owner)) {
            throw new AccessForbiddenException("Only an organization admin can create workspaces here.");
        }
        return creation.createForAccount(slug, name, null, null, owner).getId();
    }
}
