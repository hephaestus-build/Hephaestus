package de.tum.cit.aet.hephaestus.reviews.review.spi;

import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** The reviews of boards that Hephaestus can write feedback from: a run of the review stored its answers. */
public interface ApprovedBoardReviews {
    /**
     * Takes the review's write lock until the caller's transaction ends. Empty when the review is gone or has
     * no answers.
     */
    Optional<BoardReview> hold(long workspaceId, UUID reviewId);

    /**
     * @param requestedBy null after the account was removed
     * @param board the board, null after the board was removed
     */
    record BoardReview(@Nullable Long requestedBy, @Nullable Long board) {}

    boolean isApproved(long workspaceId, UUID reviewId);
}
