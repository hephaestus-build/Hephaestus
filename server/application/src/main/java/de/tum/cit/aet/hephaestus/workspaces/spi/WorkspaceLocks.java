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
     * As {@link #tryHold}, but with the lock that a foreign key takes. Only a deletion of the workspace row waits for the
     * caller or makes it {@link Hold#BUSY}. A suspension, the purge of a team workspace and any other update do neither,
     * so the caller learns only of one that committed before. A caller that writes rows of the workspace must also hold
     * a row that the purge deletes before them, as the inbox holds its event. Else its rows can outlive the purge.
     */
    Hold tryHoldKey(long workspaceId);

    /** What {@link #tryHold} and {@link #tryHoldKey} found of the workspace, and {@link #tryHoldMember} of the membership. */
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

    /**
     * As {@link #holdMember}, but it does not wait. {@link Hold#BUSY} while another transaction holds the
     * membership row to change it, such as a leave that has not committed, or holds the workspace row to delete it. A
     * leave that changes the row later has a later time than every time of the database that the caller takes after this
     * call. It first takes the key of the workspace ({@link #tryHoldKey}), so a caller that then writes rows of the
     * workspace never waits for a transaction that waits for this membership.
     */
    Hold tryHoldMember(long workspaceId, long accountId);
}
