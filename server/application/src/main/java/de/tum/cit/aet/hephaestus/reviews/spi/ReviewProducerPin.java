package de.tum.cit.aet.hephaestus.reviews.spi;

import java.util.UUID;

/** The board's writer is pinned once, while the caller holds the review's write lock. */
public interface ReviewProducerPin {
    boolean boardPinned(long workspaceId, UUID reviewId);

    /** Historical pins still prevent another writer from taking the same review. */
    boolean hasPin(long workspaceId, UUID reviewId);

    void pinBoard(long workspaceId, UUID reviewId);
}
