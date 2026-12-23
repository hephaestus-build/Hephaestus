package de.tum.cit.aet.hephaestus.workspaces.spi;

import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.util.Collection;
import java.util.Optional;

/**
 * The tenant root, locked until the caller's transaction ends. Every method joins that transaction. A returned workspace is
 * for reading and for handing on; only {@link WorkspaceRoots} changes it.
 */
public interface WorkspaceLocks {
    /** The workspace, locked. */
    Optional<Workspace> lock(long workspaceId);

    /** The workspace, locked, if it is active. */
    Optional<Workspace> lockActive(long workspaceId);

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
     * As {@link #holdActive}, but it does not wait. {@link Hold#BUSY} when another transaction holds a row lock that
     * conflicts with a share lock, such as a purge's, or when the workspace does not exist. Otherwise the workspace stays
     * share-locked until the caller's transaction ends, and the result says whether it is active.
     */
    Hold tryHold(long workspaceId);

    /**
     * As {@link #tryHold}, but with the lock that a foreign key takes. A suspension and any other plain update of the
     * workspace do not wait for the caller, and an update that is not committed does not make it {@link Hold#BUSY}. So
     * the caller learns only of a suspension that committed before. A purge and an erasure still wait for the caller.
     */
    Hold tryHoldKey(long workspaceId);

    /** What {@link #tryHold} and {@link #tryHoldKey} found. */
    enum Hold {
        ACTIVE,
        INACTIVE,
        BUSY
    }

    /**
     * The one workspace that binds the organization, locked, for a new installation on the organization. A workspace
     * that an earlier uninstall closed reopens; an admin or provider pause stays.
     */
    Optional<Workspace> lockForNewInstallation(long organizationId);

    /**
     * Share-locks the account's current membership of the workspace until the caller's transaction ends, and says
     * whether it has one. A hidden member has one. Leaving the workspace waits for the caller, and a caller after it
     * finds none. It says nothing about the account's status.
     */
    boolean holdMember(long workspaceId, long accountId);
}
