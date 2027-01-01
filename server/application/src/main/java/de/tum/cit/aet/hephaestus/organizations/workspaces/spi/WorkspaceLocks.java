package de.tum.cit.aet.hephaestus.organizations.workspaces.spi;

import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.SyncedWorkspaces.SyncedWorkspace;
import java.util.Collection;
import java.util.Optional;

/**
 * The tenant root, locked until the caller's transaction ends. Each method joins that transaction without
 * changing the workspace row.
 */
public interface WorkspaceLocks {
    /** The workspace, locked. */
    Optional<SyncedWorkspace> lock(long workspaceId);

    /** The workspace, locked, if it is active. */
    Optional<SyncedWorkspace> lockActive(long workspaceId);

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
     * As {@link #tryHold}, but with the lock that a foreign key takes. Only a {@code FOR UPDATE} of the workspace row, its
     * deletion or a change of a unique column, such as its slug, waits for the caller or makes it {@link Hold#BUSY}. A
     * purge takes a {@code FOR UPDATE} when it sweeps the rows of persons, but its first lock of the workspace is weaker.
     * A suspension takes none, so the caller learns only of one that committed before. A caller that writes rows of the
     * workspace must also hold a row that the purge deletes before them, as the inbox holds its event. Else its rows can
     * outlive the purge.
     */
    Hold tryHoldKey(long workspaceId);

    /** What {@link #tryHold} and {@link #tryHoldKey} found. */
    enum Hold {
        ACTIVE,
        INACTIVE,
        BUSY
    }

    /**
     * Share-locks the account's current membership of the workspace until the caller's transaction ends, and says
     * whether it has one. A hidden member has one. Leaving the workspace waits for the caller, and a caller after it
     * finds none. It says nothing about the account's status.
     */
    boolean holdMember(long workspaceId, long accountId);
}
