package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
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

    /**
     * Reports that feedback for the work was withheld, or that the mentor decided about the work, so that a comment that
     * requested the review gets its answer. Call it in the transaction that writes this.
     */
    void settledOnWork(long workspaceId, UUID reviewId);

    /**
     * The id of a review that the reader may read. A missing review, another person's trial and a review outside the
     * reader's teams read as unknown (404). A review of an ended submitted version reads as gone (410).
     */
    UUID requireReadable(long workspaceId, UUID reviewId, long readerAccountId, TeamContent content);

    /** Whether the review scope covers the repository and the base branch of the review's work, as both are now. */
    boolean admitsWork(long workspaceId, UUID reviewId);

    /** What occasioned the review and when it was ordered. */
    @NamedInterface(name = "review", propagate = false)
    record Timing(ReviewOrigin origin, Instant orderedAt) {}

    /** @param requestedAt when somebody or something asked for the review */
    @NamedInterface(name = "review", propagate = false)
    record SendFacts(
            UUID reviewId, ReviewStatus status, ReviewOrigin origin, long rolloutRevision, Instant requestedAt) {}
}
