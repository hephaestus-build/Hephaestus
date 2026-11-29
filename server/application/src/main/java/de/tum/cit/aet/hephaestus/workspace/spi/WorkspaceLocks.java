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
     * Share-locks these workspaces in id order until the caller's transaction ends, however long a holder runs: an
     * erasure waits for a workspace purge here instead of failing at the pool's lock bound. A caller takes this lock
     * before any row of those workspaces.
     */
    void holdForErasure(Collection<Long> workspaceIds);

    /** The workspace that holds or last held the GitHub App installation, locked. */
    Optional<Workspace> lockByInstallation(long installationId);

    /** The active workspace that holds or last held the GitHub App installation, locked. */
    Optional<Workspace> lockActiveByInstallation(long installationId);

    /** The one workspace that binds the organization, locked. */
    Optional<Workspace> lockByOrganization(long organizationId);
}
