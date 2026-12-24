package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

/** Purges again, after a database restore, a workspace that the erasure recovery manifest lists. */
public interface RestoredWorkspacePurges {

    /** @return whether it purged: false when the restore has no such workspace or it is purged already */
    boolean purgeAgain(long workspaceId);

    /** @return whether the restore holds the workspace and it is not purged */
    boolean holds(long workspaceId);
}
