package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * A team's reviews, without an admin's trials of its work: the open ones first, newest first, then the others by their
 * seal, else their close, newest first.
 */
interface TeamReviewHistoryRepository extends Repository<Review, UUID> {
    /** {@link HistoryRow#getBucket()} of a review with neither a seal nor a close. */
    int OPEN = 0;

    /** {@link HistoryRow#getBucket()} of a review with a seal or a close. */
    int CEILED = 1;

    String ROWS = """
        SELECT * FROM (
          SELECT q.id AS "reviewId",
            CASE WHEN q.sealed_at IS NULL AND q.completed_at IS NULL THEN 0 ELSE 1 END AS "bucket",
            COALESCE(q.sealed_at, q.completed_at, q.created_at) AS "orderedBy"
          FROM review q
          WHERE q.workspace_id = :workspaceId AND q.audience = 'TEAM' AND q.audience_team_id = :teamId
            AND q.""" + ReviewRepository.REVIEWED_WORK + """

        ) h
        """;

    String ORDER = " ORDER BY h.\"bucket\", h.\"orderedBy\" DESC, h.\"reviewId\" DESC LIMIT :limit";

    interface HistoryRow {
        UUID getReviewId();

        int getBucket();

        Instant getOrderedBy();
    }

    /** The newest review of one submitted version, by when it was asked for. */
    interface VersionReviewRow {
        UUID getReviewId();

        String getItemVersion();

        Instant getRequestedAt();
    }

    /** The newest of the team's reviews of each version that its reviews read. A trial is not one of them. */
    @Query(value = """
                SELECT DISTINCT ON (q.item_version)
                  q.id AS "reviewId", q.item_version AS "itemVersion", q.created_at AS "requestedAt"
                FROM review q
                WHERE q.workspace_id = :workspaceId AND q.audience = 'TEAM' AND q.audience_team_id = :teamId
                  AND q.item_version IS NOT NULL AND q.""" + ReviewRepository.REVIEWED_WORK + """

                ORDER BY q.item_version, q.created_at DESC, q.id DESC
                """, nativeQuery = true)
    List<VersionReviewRow> findNewestOfEachVersion(
            @Param("workspaceId") long workspaceId, @Param("teamId") UUID teamId);

    @Query(value = ROWS + ORDER, nativeQuery = true)
    List<HistoryRow> findFirst(
            @Param("workspaceId") long workspaceId, @Param("teamId") UUID teamId, @Param("limit") int limit);

    @Query(
            value = ROWS
                    + " WHERE h.\"bucket\" > :bucket OR (h.\"bucket\" = :bucket"
                    + " AND (h.\"orderedBy\", h.\"reviewId\") < (:orderedBy, :reviewId))"
                    + ORDER,
            nativeQuery = true)
    List<HistoryRow> findAfter(
            @Param("workspaceId") long workspaceId,
            @Param("teamId") UUID teamId,
            @Param("bucket") int bucket,
            @Param("orderedBy") Instant orderedBy,
            @Param("reviewId") UUID reviewId,
            @Param("limit") int limit);
}
