package de.tum.cit.aet.hephaestus.workspaces.authorization;

import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.access.WorkspaceElevationContext;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextHolder;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** Checks the effective workspace context. Instance-admin elevation never grants ownership. */
@Service
public class WorkspaceAccessService {

    private static final Logger log = LoggerFactory.getLogger(WorkspaceAccessService.class);

    /**
     * Requires a nonempty workspace context. Instance admins satisfy ADMIN checks, not OWNER
     * checks; the workspace filter supplies an elevated context when they have no explicit
     * membership.
     */
    public boolean hasRole(WorkspaceRole requiredRole) {
        WorkspaceContext context = WorkspaceContextHolder.getContext();
        if (context == null) {
            log.warn("Denied role check: reason=noWorkspaceContext, requiredRole={}", requiredRole);
            return false;
        }

        Set<WorkspaceRole> userRoles = context.roles();
        if (userRoles == null || userRoles.isEmpty()) {
            log.debug("Denied role check: reason=noRoles, workspaceId={}", context.id());
            return false;
        }

        for (WorkspaceRole userRole : userRoles) {
            if (userRole.isAtLeast(requiredRole)) {
                return true;
            }
        }

        if (requiredRole != WorkspaceRole.OWNER && SecurityUtils.isSuperAdmin()) {
            log.debug(
                    "Granted role check: reason=superAdminElevation, requiredRole={}," + " workspaceId={}",
                    requiredRole,
                    context.id());
            return true;
        }

        log.debug(
                "Denied role check: reason=insufficientRole, userRoles={}, requiredRole={}," + " workspaceId={}",
                userRoles,
                requiredRole,
                context.id());
        return false;
    }

    public boolean isOwner() {
        return hasRole(WorkspaceRole.OWNER);
    }

    public boolean isAdmin() {
        return hasRole(WorkspaceRole.ADMIN);
    }

    public boolean isMember() {
        return hasRole(WorkspaceRole.MEMBER);
    }

    /**
     * A membership the caller holds in this workspace.
     * Instance-admin elevation lends a role to administer a workspace, never a place in it.
     */
    public boolean isMemberWithoutElevation() {
        WorkspaceContext context = WorkspaceContextHolder.getContext();
        return context != null && context.hasMembership() && !WorkspaceElevationContext.isElevated(context.id());
    }

    /**
     * An admin or owner membership the caller holds in this workspace. Neither elevation nor the instance-admin
     * fallback of {@link #hasRole} counts.
     */
    public boolean isAdminWithoutElevation() {
        WorkspaceContext context = WorkspaceContextHolder.getContext();
        return isMemberWithoutElevation()
                && context != null
                && context.roles().stream().anyMatch(role -> role.isAtLeast(WorkspaceRole.ADMIN));
    }

    public boolean hasPermission(WorkspaceRole requiredRole) {
        return hasRole(requiredRole);
    }

    /** Only owners can manage OWNER roles; admins can manage the other roles. */
    public boolean canManageRole(WorkspaceRole targetRole) {
        WorkspaceContext context = WorkspaceContextHolder.getContext();
        if (context == null) {
            return false;
        }

        Set<WorkspaceRole> userRoles = context.roles();
        if (userRoles == null || userRoles.isEmpty()) {
            return false;
        }

        if (userRoles.contains(WorkspaceRole.OWNER)) {
            return true;
        }

        if (userRoles.contains(WorkspaceRole.ADMIN)) {
            return targetRole != WorkspaceRole.OWNER;
        }

        return targetRole != WorkspaceRole.OWNER && SecurityUtils.isSuperAdmin();
    }
}
