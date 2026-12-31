package de.tum.cit.aet.hephaestus.reviews.spi;

import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** The board's writer is pinned once, while the caller holds the review's write lock. */
public interface ReviewProducerPin {
    /**
     * Takes the review's write lock until the caller's transaction ends. Empty when the review is gone or has no
     * writer for its board.
     */
    Optional<BoardReview> holdBoardReview(long workspaceId, UUID reviewId);

    /**
     * @param requestedBy null after the account was removed
     * @param board the board as {@link SealedReviewReads} names it, null after the board was removed
     */
    record BoardReview(@Nullable Long requestedBy, @Nullable Long board) {}

    boolean boardPinned(long workspaceId, UUID reviewId);
}
