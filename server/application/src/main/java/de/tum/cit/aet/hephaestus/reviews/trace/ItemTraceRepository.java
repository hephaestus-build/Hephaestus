package de.tum.cit.aet.hephaestus.reviews.trace;

import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventState;
import de.tum.cit.aet.hephaestus.work.spi.ReviewRequestReason;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

public interface ItemTraceRepository extends Repository<Review, UUID> {
    @Query(value = """
        SELECT q.id,q.item_id AS itemId,q.state,q.reason,q.decided_at AS decidedAt,q.retry_at AS retryAt,
            q.wake_retry_at AS wakeRetryAt,q.source_unavailable AS unavailable,r.id AS reviewId
        FROM review_occasion q LEFT JOIN review r ON r.workspace_id=q.workspace_id AND r.event_id=q.id AND r.item_id=q.item_id
        WHERE q.workspace_id=:ws AND q.id IN (:ids) AND q.event_id IS NOT NULL
        """, nativeQuery = true)
    List<EventRow> decisions(long ws, Collection<UUID> ids);

    @Query(
            value = """
        SELECT q.* FROM review q WHERE q.workspace_id=:ws AND q.id IN (
          SELECT r.id FROM review r WHERE r.workspace_id=:ws AND r.item_id=:item
          UNION SELECT m.review_id FROM review_item m WHERE m.workspace_id=:ws AND m.item_id=:item)
          AND q.audience IS DISTINCT FROM 'TEAM'
          AND NOT (q.audience = 'PERSONAL' AND q.version_kind = 'SUBMITTED_VERSION')
          AND\s""" + ReviewRepository.IN_REVIEW_HISTORY + " ORDER BY q.ordered_at DESC,q.id::text DESC LIMIT 100",
            nativeQuery = true)
    List<Review> reviewsForItem(long ws, long item, long reader);

    interface EventRow {
        UUID getId();

        long getItemId();

        boolean getUnavailable();

        ItemEventState getState();

        @Nullable
        ReviewRequestReason getReason();

        @Nullable
        Instant getDecidedAt();

        @Nullable
        UUID getReviewId();

        @Nullable
        Instant getRetryAt();

        @Nullable
        Instant getWakeRetryAt();
    }
}
