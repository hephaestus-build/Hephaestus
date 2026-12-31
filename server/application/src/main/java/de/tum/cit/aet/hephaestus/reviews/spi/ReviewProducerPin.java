package de.tum.cit.aet.hephaestus.reviews.spi;

import java.util.UUID;

/** The board's writer is pinned once, while the caller holds the review's write lock. */
public interface ReviewProducerPin {
    boolean boardPinned(long workspaceId, UUID reviewId);
}
