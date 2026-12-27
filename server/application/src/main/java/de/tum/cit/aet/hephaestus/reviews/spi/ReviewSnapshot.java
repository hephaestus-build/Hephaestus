package de.tum.cit.aet.hephaestus.reviews.spi;

import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * @param invocations the runs of workflow packages that the review stored, in their stored order
 * @param eventId the occasion an event review was admitted for; null for every other review
 * @param evidenceExpiresAt when the occasion's retained record and every copy of it may no longer be used; it stays
 *     after the record is removed. Null when there is no occasion or it never kept a record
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
        List<WorkflowInvocation> invocations,
        @Nullable UUID eventId,
        @Nullable Instant evidenceExpiresAt) {
    /** The run of a workflow package that checks the practice; empty for a practice that an agent reviews alone. */
    public Optional<WorkflowInvocation> runOf(long practiceId) {
        return invocations.stream()
                .filter(run -> run.practiceIds().contains(practiceId))
                .findFirst();
    }

    public ReviewSnapshot {
        practices = List.copyOf(practices);
        invocations = List.copyOf(invocations);
        if (eventId != null && origin != ReviewOrigin.EVENT)
            throw new IllegalArgumentException("Only an event review has an occasion");
        if (evidenceExpiresAt != null && eventId == null)
            throw new IllegalArgumentException("Only an occasion retains evidence");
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
        this(id, workspaceId, item, kind, version, origin, rolloutRevision, practices, List.of(), null, null);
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
