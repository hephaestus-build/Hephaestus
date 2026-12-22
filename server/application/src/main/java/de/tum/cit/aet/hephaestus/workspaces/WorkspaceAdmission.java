package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.Workspace.WorkspaceStatus;
import java.util.Optional;

/**
 * How an account's own membership row admits it to a workspace. The workspace filter and the reads that cross the
 * caller's workspaces both ask {@link #serves} and {@link #roleOf} here, so they agree on which workspaces serve and
 * which memberships still hold a role. What else each of them admits is its own. Instance-admin elevation is never
 * granted here.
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
     * The role with which a member reads a team workspace from outside it: none for a left membership, a workspace
     * that does not serve its routes, or a personal space.
     */
    public static Optional<WorkspaceRole> teamRole(Workspace workspace, Membership row) {
        return serves(workspace) && !workspace.isPersonal() ? roleOf(row) : Optional.empty();
    }
}
