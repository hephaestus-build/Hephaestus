package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

public interface ReviewTimingRepository extends Repository<Review, UUID> {
    /** The most reviews that one call of {@link #window} returns. */
    int WINDOW_PAGE = 1000;

    /**
     * The reviews whose timings the reader may see. Hidden reviews are left out here, and ended reviews in
     * {@link ReviewTimingFactsQueryService#window} (ADR 0167).
     */
    @Query(
            value = """
        SELECT q.id,q.created_at AS createdAt FROM review q WHERE q.workspace_id=:workspaceId AND q.""" + ReviewRepository.REVIEWED_WORK + """

          AND q.created_at>=:from AND q.created_at<:to AND NOT\s""" + TeamAudience.REVIEW_HIDDEN + """

          AND (CAST(:afterTime AS timestamptz) IS NULL
            OR (q.created_at,q.id::text)>(CAST(:afterTime AS timestamptz),CAST(:afterId AS text)))
        ORDER BY q.created_at,q.id::text LIMIT\s""" + WINDOW_PAGE,
            nativeQuery = true)
    List<CursorRow> window(
            long workspaceId,
            Instant from,
            Instant to,
            String readableTeams,
            @Nullable Instant afterTime,
            @Nullable UUID afterId);

    @Query(
            value = "SELECT COUNT(*) AS pieces, COUNT(DISTINCT f.review_id) AS reviews FROM feedback f"
                    + " WHERE f.workspace_id=:workspaceId AND f.stop_reason='ITEM_MERGED'"
                    + " AND f.created_at>=:from AND f.created_at<:to AND " + TeamAudience.FEEDBACK_READABLE,
            nativeQuery = true)
    WithheldRow withheldAfterMerge(
            long workspaceId, Instant from, Instant to, String readableTeams, String endedReviews);

    @Query(
            value = """
        SELECT r.id,r.origin,r.created_at AS createdAt,r.completed_at AS completedAt,
               r.status,
               r.item_id AS itemId, r.event_id AS eventId,
               (SELECT MIN(cp.posted_at) FROM feedback f JOIN feedback_copy c
                  ON c.feedback_id=f.id AND c.workspace_id=f.workspace_id
                  JOIN LATERAL public.comment_receipts(c.workspace_id,ARRAY[c.id]) cp ON cp.owner_id=c.feedback_id
                WHERE f.workspace_id=r.workspace_id AND f.review_id=r.id AND f.destination='ON_WORK'
                  AND f.checks->'APPROVED' IS NULL AND\s""" + TeamAudience.FEEDBACK_READABLE + """
                ) AS firstPostedAt,
               (SELECT MIN(f.delivered_at) FROM feedback f WHERE f.workspace_id=r.workspace_id
                  AND f.review_id=r.id AND f.destination='PRACTICE_PAGE'
                  AND\s""" + TeamAudience.FEEDBACK_READABLE + """
                ) AS firstReadAt
        FROM review r
        WHERE r.workspace_id=:workspaceId AND r.id IN (:ids) ORDER BY r.id::text
        """,
            nativeQuery = true)
    List<TimelineRow> timelines(long workspaceId, Collection<UUID> ids, String readableTeams, String endedReviews);

    interface WithheldRow {
        long getPieces();

        long getReviews();
    }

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

        String getStatus();

        long getItemId();

        @Nullable
        UUID getEventId();

        @Nullable
        Instant getFirstPostedAt();

        @Nullable
        Instant getFirstReadAt();
    }
}
