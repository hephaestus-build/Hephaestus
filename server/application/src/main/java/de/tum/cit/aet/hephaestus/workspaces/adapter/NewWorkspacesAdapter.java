package de.tum.cit.aet.hephaestus.workspaces.adapter;

import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountRoleHold;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountRoleHold.HeldRole;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AdminPasskeyAccess;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.HumanAccountRefusedException;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.errors.AccessForbiddenException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceProperties;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceService;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceSlugService;
import de.tum.cit.aet.hephaestus.workspaces.spi.NewWorkspaces;
import de.tum.cit.aet.hephaestus.workspaces.spi.SyncedWorkspaces.SyncedWorkspace;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLookup;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceMemberships;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Slf4j
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class NewWorkspacesAdapter implements NewWorkspaces {
    private final WorkspaceService creation;
    private final WorkspaceSlugService slugs;
    private final WorkspaceLookup lookup;
    private final MembershipService membership;
    private final WorkspaceMemberships memberships;
    private final WorkspaceProperties settings;
    private final AdminPasskeyAccess passkeyAccess;
    private final Removals removals;
    private final AccountRoleHold roles;

    @Override
    public void requireCreationAllowed() {
        boolean adminOnly = settings.creationPolicy() == WorkspaceProperties.CreationPolicy.ADMIN_ONLY;
        if (adminOnly && !SecurityUtils.isSuperAdmin()) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN, "An instance admin must create workspaces on this deployment.");
        }
        passkeyAccess.requireWorkspaceAdmin(false, adminOnly, true);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public long createForPerson(String slug, String name, String login, AccountType type, long owner) {
        if (!removals.holdForAccount(owner, Removals.AccountWrite.CONTENT)) {
            throw new AccessForbiddenException("This account cannot create a workspace. Sign in again.");
        }
        if (settings.creationPolicy() == WorkspaceProperties.CreationPolicy.ADMIN_ONLY
                && roles.hold(owner) != HeldRole.INSTANCE_ADMIN) {
            throw new AccessForbiddenException("An instance admin must create workspaces on this deployment.");
        }
        return creation.createForAccount(slug, name, login, type, owner).getId();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public long createDefault(String login, String fallbackSlug, String name, AccountType type, long ownerUserId) {
        String slug = slugs.allocate(login, fallbackSlug);
        return creation.createWorkspace(slug, name, login, type, ownerUserId).getId();
    }

    @Override
    public List<Long> matching(String login) {
        return lookup.findByAccountLogin(login).stream()
                .map(SyncedWorkspace::id)
                .toList();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void addAdminToDefault(String login, long userId) {
        lookup.findDefault(login).ifPresent(workspace -> ensureAdmin(workspace, userId));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void addAdmin(long workspaceId, long userId) {
        ensureAdmin(lookup.find(workspaceId).orElseThrow(), userId);
    }

    private void ensureAdmin(Workspace workspace, long userId) {
        long accountId;
        try {
            accountId = membership.accountIdForUser(userId);
        } catch (HumanAccountRefusedException refused) {
            // The default admin is optional. A refused identity does not stop the bootstrap.
            log.debug("Skipped default admin addition: reason={}", refused.refusal());
            return;
        }
        if (memberships.hasMembership(workspace.getId(), accountId)) return;
        try {
            membership.createMembership(workspace, accountId, WorkspaceRole.ADMIN);
            log.info("Added default admin to workspace: workspaceId={}, role=ADMIN", workspace.getId());
        } catch (IllegalArgumentException ex) {
            log.debug("Skipped default admin addition: workspaceId={}", workspace.getId(), ex);
        }
    }
}
