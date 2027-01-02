package de.tum.cit.aet.hephaestus.reviews.runs.spi;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewOrigin;
import java.util.Optional;
import java.util.UUID;

/** Frozen product facts needed to prepare a review on the server. */
public interface ReviewSnapshotQuery {
    Optional<ReviewSnapshot> find(long workspaceId, UUID reviewId);

    /** What the end of a job reads of its review. It needs no item, so it also finds a review whose item was removed. */
    Optional<KindAndOrigin> kindAndOrigin(long workspaceId, UUID reviewId);

    record KindAndOrigin(ReviewKind kind, ReviewOrigin origin) {}

    /**
     * What a seal reads of a review before it holds the review's lock: its kind, origin and work. It
     * loads no entity, so the seal's first load of the review is the locked one. Empty while {@link #find} would be.
     */
    Optional<AudienceFacts> audienceFacts(long workspaceId, UUID reviewId);

    record AudienceFacts(ReviewKind kind, ReviewOrigin origin, ItemRef item) {}
}
