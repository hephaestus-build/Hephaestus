package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.Workspace.WorkspaceStatus;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;

/**
 * How an account is admitted to a workspace. The workspace filter, the reads that cross the caller's workspaces and the
 * recheck of an open stream all ask {@link #serves} and {@link #roleOf} here, so they agree on which workspaces serve
 * and which memberships still hold a role. What else each of them admits is its own. The filter and the recheck also
 * share the rules for an instance admin. The filter alone asks for the passkey and records the elevation.
 */
public final class WorkspaceAdmission {

    private WorkspaceAdmission() {}

    /** The role that the row grants; none once the account has left. */
    public static Optional<WorkspaceRole> roleOf(Membership row) {
        return row.getLeftAt() == null ? Optional.of(row.getRole()) : Optional.empty();
    }

    /** Whether the workspace serves its ordinary routes: a suspended or purged one does not. */
    public static boolean serves(Workspace workspace) {
        return workspace.getStatus() == WorkspaceStatus.ACTIVE;
    }

    /**
     * Whether an instance admin can give the workspace an owner. A closed one cannot resume, and only an owner can
     * have it erased, so it admits the appointment too. A suspended one resumes first, by an admin or at GitHub. A personal space keeps its person.
     */
    public static boolean admitsOwnerAppointment(Workspace workspace) {
        return !workspace.isPersonal() && (serves(workspace) || workspace.getClosingAt() != null);
    }

    /**
     * The roles that elevation lends an account with no role of its own: ADMIN to an instance admin in a team workspace,
     * never OWNER, and nothing in a personal space.
     */
    public static Set<WorkspaceRole> elevatedRoles(Workspace workspace, boolean instanceAdmin) {
        return instanceAdmin && !workspace.isPersonal() ? Set.of(WorkspaceRole.ADMIN) : Set.of();
    }

    /**
     * Whether the roles reach the required one. An instance admin who holds any role here also reaches ADMIN. Only the
     * OWNER role itself reaches OWNER.
     */
    public static boolean grants(Set<WorkspaceRole> roles, boolean instanceAdmin, WorkspaceRole required) {
        return roles.stream().anyMatch(role -> role.isAtLeast(required))
                || (!roles.isEmpty() && instanceAdmin && required != WorkspaceRole.OWNER);
    }

    /**
     * The roles that someone with these roles can give, change or take away: all of them for an owner, every role except
     * OWNER for whoever reaches ADMIN, and none for the others.
     */
    static Set<WorkspaceRole> managedRoles(Set<WorkspaceRole> roles, boolean instanceAdmin) {
        if (grants(roles, instanceAdmin, WorkspaceRole.OWNER)) return EnumSet.allOf(WorkspaceRole.class);
        if (grants(roles, instanceAdmin, WorkspaceRole.ADMIN))
            return EnumSet.complementOf(EnumSet.of(WorkspaceRole.OWNER));
        return Set.of();
    }

    /**
     * The role with which a member reads a team workspace from outside it: none for a left membership, a workspace
     * that does not serve its routes, or a personal space.
     */
    public static Optional<WorkspaceRole> teamRole(Workspace workspace, Membership row) {
        return serves(workspace) && !workspace.isPersonal() ? roleOf(row) : Optional.empty();
    }
}
