package de.tum.cit.aet.hephaestus.organizations.workspaces.authorization;

import de.tum.cit.aet.hephaestus.accounts.account.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceProperties;
import de.tum.cit.aet.hephaestus.platform.web.errors.AccessForbiddenException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component("workspaceSecure")
@RequiredArgsConstructor
public class WorkspaceSecurityExpressions {

    private final WorkspaceAccessService accessService;

    private final WorkspaceProperties settings;

    /** Decide before asking for a recent sign-in. The write checks the role again under lock. */
    public boolean canCreate() {
        if (settings.creationPolicy() == WorkspaceProperties.CreationPolicy.SELF_SERVICE
                || SecurityUtils.isOrganizationAdmin()) {
            return true;
        }
        // The exception carries the reason. A false would answer with the general refusal.
        throw new AccessForbiddenException("Only an organization admin can create workspaces here.");
    }

    /**
     * Check if user is authenticated and has ADMIN role or higher in the workspace.
     * Use: @RequireAtLeastWorkspaceAdmin
     *
     * @return true if user is an admin or owner
     */
    public boolean isAdmin() {
        return accessService.isAdmin();
    }

    /**
     * Check if user is authenticated and has OWNER role in the workspace.
     * Use: @RequireWorkspaceOwner
     *
     * @return true if user is the owner
     */
    public boolean isOwner() {
        return accessService.isOwner();
    }

    /**
     * Check if user is authenticated and has at least MEMBER role in the workspace. Use in SpEL:
     * {@code @PreAuthorize("@workspaceSecure.isMember()")}.
     *
     * @return true if user has any workspace role (MEMBER, ADMIN, or OWNER)
     */
    public boolean isMember() {
        return accessService.isMember();
    }

    /**
     * Like {@link #isMember()}, but instance-admin elevation does not count: for what a workspace
     * offers its own members, such as Hephaestus. Use in SpEL:
     * {@code @PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")}.
     *
     * @return true if the caller holds a workspace membership
     */
    public boolean isMemberWithoutElevation() {
        return accessService.isMemberWithoutElevation();
    }

    /**
     * Like {@link #isAdmin()}, but only an admin or owner membership counts, not instance-admin elevation. Use in SpEL
     * through {@link RequireWorkspaceAdminMembership}.
     *
     * @return true if the caller holds an admin or owner membership of the workspace
     */
    public boolean isAdminWithoutElevation() {
        return accessService.isAdminWithoutElevation();
    }
}
