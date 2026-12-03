package de.tum.cit.aet.hephaestus.workspace.spi;

import de.tum.cit.aet.hephaestus.workspace.Workspace;
import java.util.Collection;
import java.util.Optional;

/**
 * The tenant root, locked until the caller's transaction ends. Every method joins that transaction. A returned workspace is
 * for reading and for handing on; only {@link WorkspaceRoots} changes it.
 */
public interface WorkspaceLocks {
    /** The workspace, locked. */
    Optional<Workspace> lock(long workspaceId);

    /**
     * Share-locks the workspace until the caller's transaction ends, and says whether it is active. A suspension, a
     * purge or an erasure of the workspace waits for the caller, and a caller after one of them finds it inactive.
     * Callers of one workspace do not wait for each other.
     */
    boolean holdActive(long workspaceId);

    /**
     * Share-locks these workspaces in id order until the caller's transaction ends, before any row of them: an erasure
     * step then waits for a workspace purge here, within the lock bound.
     */
    void holdForErasure(Collection<Long> workspaceIds);

    /**
     * As {@link #holdActive}, but the lock is exclusive: for a caller that adds to the workspace's roster, which every
     * roster change does under the exclusive lock. A caller that took the shared lock first would deadlock with a
     * second such caller, so this comes first.
     */
    boolean lockActive(long workspaceId);

    /** As {@link #holdActive}, but it does not wait: false also while another transaction holds the workspace. */
    boolean tryHoldActive(long workspaceId);

    /** The workspace that holds or last held the GitHub App installation, locked. */
    Optional<Workspace> lockByInstallation(long installationId);

    /** The active workspace that holds or last held the GitHub App installation, locked. */
    Optional<Workspace> lockActiveByInstallation(long installationId);

    /** The one workspace that binds the organization, locked. */
    Optional<Workspace> lockByOrganization(long organizationId);

    /**
     * Share-locks the account's current membership of the workspace until the caller's transaction ends, and says
     * whether it has one. A hidden member has one. Leaving the workspace waits for the caller, and a caller after it
     * finds none. It says nothing about the account's status.
     */
    boolean holdMember(long workspaceId, long accountId);
}
