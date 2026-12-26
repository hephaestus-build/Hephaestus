package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.modulith.NamedInterface;

/**
 * The values of a review that the Mentor reads when it delivers feedback, and what it reports of that delivery. Each
 * read is empty for a missing review.
 */
@NamedInterface(name = "review", propagate = false)
public interface FeedbackReviews {
    Optional<Timing> timing(long workspaceId, UUID reviewId);

    Optional<DeliveryTarget> target(long workspaceId, UUID reviewId);

    Optional<CompositionTrace> trace(long workspaceId, UUID reviewId);

    /** The composition records of these reviews, read in one query. A missing review has no record. */
    List<CompositionTrace> traces(long workspaceId, Collection<UUID> reviewIds);

    /** What a send of feedback of these reviews reads, in one query. A missing review has no entry. */
    List<SendFacts> sendFacts(long workspaceId, Collection<UUID> reviewIds);

    /** What a review that a comment requested did, once it ended. Empty before that, and for every other review. */
    Optional<CommentedReview> endedForComment(long workspaceId, UUID reviewId);

    /**
     * The id of a review that the reader may read. A missing review, another person's trial and a review outside the
     * reader's teams read as unknown (404). A review of an ended submitted version reads as gone (410).
     */
    UUID requireReadable(long workspaceId, UUID reviewId, long readerAccountId, TeamContent content);

    /** Whether the review scope covers the repository and the base branch of the review's work, as both are now. */
    boolean admitsWork(long workspaceId, UUID reviewId);

    /** The comment that requested an ended review, and what the review did. */
    @NamedInterface(name = "review", propagate = false)
    record CommentedReview(long itemId, ReviewRequest.CommentAnswer command, Did did) {
        @NamedInterface(name = "review", propagate = false)
        public enum Did {
            /** It measured at least one practice. */
            REVIEWED,
            /** Earlier records can say that the comment failed even when the writer never confirmed one was due. */
            WRITING_UNCONFIRMED,
            /** Nothing that the practices read had changed, so every earlier result stands. */
            KEPT_EVERY_RESULT,
            /** It stopped, or no practice could be measured. */
            NOT_REVIEWED
        }
    }

    /** What occasioned the review and when it was ordered. */
    @NamedInterface(name = "review", propagate = false)
    record Timing(ReviewOrigin origin, Instant orderedAt) {}

    /** @param requestedAt when somebody or something asked for the review */
    @NamedInterface(name = "review", propagate = false)
    record SendFacts(
            UUID reviewId, ReviewStatus status, ReviewOrigin origin, long rolloutRevision, Instant requestedAt) {}
}
