package de.tum.cit.aet.hephaestus.reviews.runs.spi;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.PinnedPractice;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * @param eventId the occasion an event review was admitted for; null for every other review
 */
public record ReviewSnapshot(
        UUID id,
        long workspaceId,
        ItemRef item,
        ReviewKind kind,
        @Nullable ItemVersion version,
        ReviewOrigin origin,
        long rolloutRevision,
        List<PinnedPractice> practices,
        @Nullable UUID eventId) {
    public ReviewSnapshot {
        practices = List.copyOf(practices);
        if (eventId != null && origin != ReviewOrigin.EVENT)
            throw new IllegalArgumentException("Only an event review has an occasion");
    }

    public ReviewSnapshot(
            UUID id,
            long workspaceId,
            ItemRef item,
            ReviewKind kind,
            @Nullable ItemVersion version,
            ReviewOrigin origin,
            long rolloutRevision,
            List<PinnedPractice> practices) {
        this(id, workspaceId, item, kind, version, origin, rolloutRevision, practices, null);
    }

    /** {@link #occasion(ReviewKind, ReviewOrigin, UUID)} of this review. */
    public @Nullable UUID occasion() {
        return occasion(kind, origin, eventId);
    }

    /**
     * The occasion that a review's capture reads, or null when the capture reads the work as it is. Every later read
     * of the same sources, to start a practice or to keep its feedback, reads this occasion too, so unchanged work
     * reads the same.
     */
    public static @Nullable UUID occasion(ReviewKind kind, ReviewOrigin origin, @Nullable UUID eventId) {
        return kind == ReviewKind.ITEM && origin == ReviewOrigin.EVENT ? eventId : null;
    }
}
