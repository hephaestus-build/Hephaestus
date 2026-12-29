package de.tum.cit.aet.hephaestus.workspaces.adapter;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountRoleHold;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountRoleHold.HeldRole;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AdminPasskeyAccess;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.errors.AccessForbiddenException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceProperties;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceService;
import de.tum.cit.aet.hephaestus.workspaces.spi.NewWorkspaces;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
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
    public long createForPerson(
            String slug, String name, @Nullable String login, @Nullable AccountType type, long owner) {
        var write = login == null ? Removals.AccountWrite.RECORD : Removals.AccountWrite.CONTENT;
        if (!removals.holdForAccount(owner, write)) {
            throw new AccessForbiddenException("This account cannot create a workspace. Sign in again.");
        }
        if (settings.creationPolicy() == WorkspaceProperties.CreationPolicy.ADMIN_ONLY
                && roles.hold(owner) != HeldRole.INSTANCE_ADMIN) {
            throw new AccessForbiddenException("An instance admin must create workspaces on this deployment.");
        }
        return creation.createForAccount(slug, name, login, type, owner).getId();
    }
}
