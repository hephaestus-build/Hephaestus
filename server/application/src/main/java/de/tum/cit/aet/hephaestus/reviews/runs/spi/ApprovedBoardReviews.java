package de.tum.cit.aet.hephaestus.reviews.runs.spi;

import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** The reviews of boards on which Hephaestus may give feedback. */
public interface ApprovedBoardReviews {
    /**
     * Takes the review's write lock until the caller's transaction ends. Empty when the review is gone or its
     * feedback is not approved.
     */
    Optional<BoardReview> hold(long workspaceId, UUID reviewId);

    /**
     * @param requestedBy null after the account was removed
     * @param board the board as {@link SealedReviewReads} names it, null after the board was removed
     */
    record BoardReview(@Nullable Long requestedBy, @Nullable Long board) {}

    boolean isApproved(long workspaceId, UUID reviewId);
}
