package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewEnded.NotStarted;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewRequest.CommentAnswer;
import java.util.UUID;

/**
 * What became of a review that a comment asked for. {@link CommentRequests} takes it in the same transaction. It is an
 * event because the sends of a shared session read the reviews, and the end of a review comes from there.
 */
sealed interface CommentRequest {
    /** A review ended. It is also told for a review that no comment asked for. */
    record Ended(long workspaceId, UUID reviewId) implements CommentRequest {}

    record NotReviewed(long workspaceId, long itemId, CommentAnswer command, NotStarted reason)
            implements CommentRequest {}
}
