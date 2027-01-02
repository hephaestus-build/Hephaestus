package de.tum.cit.aet.hephaestus.reviews.history;

import de.tum.cit.aet.hephaestus.reviews.runs.model.ReviewOccasion;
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
     * request for a review, its dismissal and another state change no work.
     */
    @NativeQuery("""
        SELECT e.item_id, e.recorded_at, e.name, o.reason, o.state, r.id, r.status,
            EXISTS (SELECT 1 FROM reviews.review_workflow w WHERE w.workspace_id=r.workspace_id AND w.review_id=r.id
                AND w.reason='START_UNCONFIRMED')
        FROM public.current_item_event e
        LEFT JOIN review_occasion o ON o.workspace_id=e.workspace_id AND o.item_id=e.item_id
          AND o.event_id=e.id AND o.item_version IS NOT DISTINCT FROM e.item_version
        LEFT JOIN review r ON r.workspace_id=e.workspace_id AND r.item_id=e.item_id
          AND r.event_id=e.id AND r.item_version=e.item_version
        WHERE e.workspace_id=:workspaceId AND e.connection_id=:connectionId
          AND e.kind IN (:kinds)
          AND e.found_by IN ('WEBHOOK','SYNC') AND e.name NOT IN
              ('review_requested','request_removed','review_dismissed','returned_to_draft','reopened')
        ORDER BY e.recorded_at DESC, e.id DESC
        LIMIT 1
        """)
    Optional<Decision> last(long workspaceId, long connectionId, List<String> kinds);
}
