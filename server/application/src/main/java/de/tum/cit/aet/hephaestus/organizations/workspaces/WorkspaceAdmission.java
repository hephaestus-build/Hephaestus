package de.tum.cit.aet.hephaestus.organizations.workspaces;

import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace.WorkspaceStatus;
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

    /** A workspace role never follows from an instance role. */
    public static boolean grants(Set<WorkspaceRole> roles, WorkspaceRole required) {
        return roles.stream().anyMatch(role -> role.isAtLeast(required));
    }

    /**
     * The roles that someone with these roles can give, change or take away: all of them for an owner, every role except
     * OWNER for whoever reaches ADMIN, and none for the others.
     */
    static Set<WorkspaceRole> managedRoles(Set<WorkspaceRole> roles) {
        if (grants(roles, WorkspaceRole.OWNER)) return EnumSet.allOf(WorkspaceRole.class);
        if (grants(roles, WorkspaceRole.ADMIN)) return EnumSet.complementOf(EnumSet.of(WorkspaceRole.OWNER));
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
