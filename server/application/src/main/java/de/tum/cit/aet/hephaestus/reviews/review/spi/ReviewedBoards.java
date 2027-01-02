package de.tum.cit.aet.hephaestus.reviews.review.spi;

import java.util.Collection;
import java.util.Set;
import java.util.UUID;

/** The board and version state that Hephaestus needs for feedback (ADR 0165). */
public interface ReviewedBoards {
    /**
     * Whether the workspace has the board, with its row share-locked until the caller's transaction ends. Requires a
     * transaction.
     */
    boolean hold(long workspaceId, long boardId);

    /** As {@link #hold}, but it does not wait: false also while another transaction holds the row. */
    boolean tryHold(long workspaceId, long boardId);

    /** Those of {@code versionIds} that are no available version of the board. */
    Set<UUID> endedVersions(long workspaceId, long boardId, Collection<UUID> versionIds);
}
