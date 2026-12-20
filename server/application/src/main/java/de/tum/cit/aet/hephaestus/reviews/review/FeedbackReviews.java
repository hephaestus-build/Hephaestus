package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.modulith.NamedInterface;

/** The values of a review that the Mentor reads when it delivers feedback. Each read is empty for a missing review. */
@NamedInterface(name = "review", propagate = false)
public interface FeedbackReviews {
    Optional<Timing> timing(long workspaceId, UUID reviewId);

    Optional<DeliveryTarget> target(long workspaceId, UUID reviewId);

    /** What occasioned the review and when it was ordered. */
    @NamedInterface(name = "review", propagate = false)
    record Timing(ReviewOrigin origin, Instant orderedAt) {}
}
