package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewOccasion;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
interface LastChangeReviewRepository extends Repository<ReviewOccasion, UUID> {
    record Decision(
            long itemId,
            Instant seenAt,
            String event,
            @Nullable String occasion,
            @Nullable String state,
            @Nullable UUID reviewId,
            @Nullable String status,
            boolean startUnconfirmed) {}

    /**
     * A change has one acting connection. The event, its decision and the review must describe the same version. A
     * request for a review changes no work.
     */
    @NativeQuery("""
        SELECT e.item_id, e.recorded_at, e.name, o.reason, o.state, r.id, r.status,
            EXISTS (SELECT 1 FROM review_target t WHERE t.workspace_id=r.workspace_id AND t.review_id=r.id
                AND t.reason='START_UNCONFIRMED')
        FROM item_connection c
        JOIN item i ON i.workspace_id=c.workspace_id AND i.id=c.item_id AND i.acting_connection_id=c.connection_id
        JOIN item_event e ON e.workspace_id=i.workspace_id AND e.item_id=i.id
        LEFT JOIN review_occasion o ON o.workspace_id=e.workspace_id AND o.item_id=e.item_id
          AND o.event_id=e.id AND o.item_version IS NOT DISTINCT FROM e.item_version
        LEFT JOIN review r ON r.workspace_id=e.workspace_id AND r.item_id=e.item_id
          AND r.event_id=e.id AND r.item_version=e.item_version
        WHERE c.workspace_id=:workspaceId AND c.connection_id=:connectionId
          AND i.removed_at IS NULL AND i.kind IN (:kinds)
          AND e.found_by IN ('WEBHOOK','SYNC') AND e.name !~ '[.](review_requested|request_removed)$'
        ORDER BY e.recorded_at DESC, e.id DESC
        LIMIT 1
        """)
    Optional<Decision> last(long workspaceId, long connectionId, List<String> kinds);
}
