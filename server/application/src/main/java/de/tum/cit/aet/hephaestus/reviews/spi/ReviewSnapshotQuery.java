package de.tum.cit.aet.hephaestus.reviews.spi;

import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Frozen product facts needed to prepare a review on the server. */
public interface ReviewSnapshotQuery {
    Optional<ReviewSnapshot> find(long workspaceId, UUID reviewId);

    /** What the end of a job reads of its review. It needs no item, so it also finds a review whose item was removed. */
    Optional<KindAndOrigin> kindAndOrigin(long workspaceId, UUID reviewId);

    record KindAndOrigin(ReviewKind kind, ReviewOrigin origin) {}

    /** When the review was requested, even if the item has since been removed. */
    Optional<Instant> requestedAt(long workspaceId, UUID reviewId);

    /** Whether a comment on this work requested the review. The composer never receives the comment or its address. */
    boolean requestedByComment(long workspaceId, UUID reviewId, long itemId);

    /** The project team whose members read the review; empty unless the review's audience is a team. */
    Optional<UUID> audienceTeamId(long workspaceId, UUID reviewId);

    /**
     * What a seal reads of a review before it holds the review's lock: its kind, origin, work and team audience. It
     * loads no entity, so the seal's first load of the review is the locked one. Empty while {@link #find} would be.
     */
    Optional<AudienceFacts> audienceFacts(long workspaceId, UUID reviewId);

    /** @param audienceTeamId the team whose members read the review, or null unless its audience is a team */
    record AudienceFacts(
            ReviewKind kind,
            ReviewOrigin origin,
            ItemRef item,
            @Nullable UUID audienceTeamId) {}

    /**
     * The pinned practices of each review {@link #find} finds, keyed by review id, read in a fixed number of queries.
     * A review that {@link #find} would not find is absent.
     */
    Map<UUID, List<PinnedPractice>> findPinned(long workspaceId, Collection<UUID> reviewIds);

    Optional<BigDecimal> budgetUsd(long workspaceId, UUID reviewId);
}
