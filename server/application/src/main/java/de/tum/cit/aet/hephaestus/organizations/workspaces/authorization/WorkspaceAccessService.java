package de.tum.cit.aet.hephaestus.organizations.workspaces.authorization;

import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceAdmission;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceElevationContext;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** Checks the effective workspace context. Instance-admin elevation never grants ownership. */
@Service
public class WorkspaceAccessService {

    private static final Logger log = LoggerFactory.getLogger(WorkspaceAccessService.class);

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

        if (WorkspaceAdmission.grants(userRoles, requiredRole)) {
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
     * An admin or owner membership the caller holds in this workspace. Emergency access does not count.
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
}
