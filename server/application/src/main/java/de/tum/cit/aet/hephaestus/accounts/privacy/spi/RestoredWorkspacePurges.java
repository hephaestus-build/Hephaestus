package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.time.Instant;

/** Purges again, after a database restore, a workspace that the erasure recovery manifest lists. */
public interface RestoredWorkspacePurges {

    /** @return whether it purged: false when the restore has no such workspace or it is purged already */
    boolean purgeAgain(long workspaceId);

    /**
     * Marks a restored workspace again as deleted by its owner at {@code requestedAt}, so the server finishes the
     * deletion after the recovery. A workspace that the restore lacks, or that is purged, changes nothing.
     */
    void requestDeletionAgain(long workspaceId, Instant requestedAt);

    /** @return whether the restore holds the workspace and it is not purged */
    boolean holds(long workspaceId);
}
