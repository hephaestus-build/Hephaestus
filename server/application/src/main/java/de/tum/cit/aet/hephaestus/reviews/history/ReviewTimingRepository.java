package de.tum.cit.aet.hephaestus.reviews.history;

import de.tum.cit.aet.hephaestus.reviews.checks.BoardAudience;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRepository;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
public interface ReviewTimingRepository extends Repository<Review, UUID> {
    /** The most reviews that one call of {@link #window} returns. */
    int WINDOW_PAGE = 1000;

    /**
     * The reviews whose timings the reader may see. A board review is left out (ADR 0167).
     */
    @Query(
            value = """
        SELECT q.id,q.created_at AS createdAt FROM review q WHERE q.workspace_id=:workspaceId AND q.""" + ReviewRepository.REVIEWED_WORK + """

          AND q.created_at>=:from AND q.created_at<:to AND NOT\s""" + BoardAudience.REVIEW_HIDDEN + """

          AND (CAST(:afterTime AS timestamptz) IS NULL
            OR (q.created_at,q.id::text)>(CAST(:afterTime AS timestamptz),CAST(:afterId AS text)))
        ORDER BY q.created_at,q.id::text LIMIT\s""" + WINDOW_PAGE,
            nativeQuery = true)
    List<CursorRow> window(
            long workspaceId, Instant from, Instant to, @Nullable Instant afterTime, @Nullable UUID afterId);

    @Query(value = """
        SELECT r.id,r.origin,r.created_at AS createdAt,r.completed_at AS completedAt,r.work_feedback_at AS workFeedbackAt,
               r.status,
               r.item_id AS itemId, r.event_id AS eventId
        FROM review r
        WHERE r.workspace_id=:workspaceId AND r.id IN (:ids) ORDER BY r.id::text
        """, nativeQuery = true)
    List<TimelineRow> timelines(long workspaceId, Collection<UUID> ids);

    interface CursorRow {
        UUID getId();

        Instant getCreatedAt();
    }

    interface TimelineRow {
        UUID getId();

        String getOrigin();

        Instant getCreatedAt();

        @Nullable
        Instant getCompletedAt();

        @Nullable
        Instant getWorkFeedbackAt();

        String getStatus();

        long getItemId();

        @Nullable
        UUID getEventId();
    }
}
