package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.modulith.NamedInterface;

/** The values of a review that the Mentor reads when it delivers feedback. Each read is empty for a missing review. */
@NamedInterface(name = "review", propagate = false)
public interface FeedbackReviews {
    Optional<Timing> timing(long workspaceId, UUID reviewId);

    Optional<DeliveryTarget> target(long workspaceId, UUID reviewId);

    Optional<CompositionTrace> trace(long workspaceId, UUID reviewId);

    /** The composition records of these reviews, read in one query. A missing review has no record. */
    List<CompositionTrace> traces(long workspaceId, Collection<UUID> reviewIds);

    /** What occasioned the review and when it was ordered. */
    @NamedInterface(name = "review", propagate = false)
    record Timing(ReviewOrigin origin, Instant orderedAt) {}
}
