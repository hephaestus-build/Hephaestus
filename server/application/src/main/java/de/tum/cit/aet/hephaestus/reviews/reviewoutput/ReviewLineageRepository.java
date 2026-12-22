package de.tum.cit.aet.hephaestus.reviews.reviewoutput;

import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.TeamAudience;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface ReviewLineageRepository extends Repository<Result, UUID> {

    @Query(value = """
        SELECT r.id FROM result r WHERE r.workspace_id = :workspaceId AND r.review_id = :reviewId
        ORDER BY r.recorded_at DESC, r.id DESC LIMIT :limit
        """, nativeQuery = true)
    List<UUID> findResultsOfReview(
            @Param("workspaceId") long workspaceId, @Param("reviewId") UUID reviewId, @Param("limit") int limit);

    String FEEDBACK_COLUMNS = """
        SELECT f.id, f.review_id AS "reviewId", f.item_id AS "itemId", f.destination, f.state,
               f.delivered_at AS "deliveredAt", f.replaces_id AS "replacesId", f.created_at AS "createdAt",
               COALESCE((SELECT d.action = 'WITHDRAW' FROM feedback_decision d
                  WHERE d.feedback_id = f.id AND d.workspace_id = f.workspace_id
                    AND d.action IN ('WITHDRAW', 'RESTORE')
                  ORDER BY d.decided_at DESC, d.id DESC LIMIT 1), false) AS withdrawn
        FROM feedback f
        """;

    @Query(value = FEEDBACK_COLUMNS + """
        WHERE f.workspace_id = :workspaceId AND f.id IN (:ids) AND\s""" + TeamAudience.FEEDBACK_READABLE + """
        ORDER BY f.created_at DESC, f.id DESC
        """, nativeQuery = true)
    List<FeedbackRow> findFeedback(
            @Param("workspaceId") long workspaceId,
            @Param("ids") Collection<UUID> ids,
            @Param("readableTeams") String readableTeams,
            @Param("endedReviews") String endedReviews);

    interface FeedbackRow {
        UUID getId();

        UUID getReviewId();

        @Nullable
        Long getItemId();

        String getDestination();

        String getState();

        @Nullable
        Instant getDeliveredAt();

        @Nullable
        UUID getReplacesId();

        Instant getCreatedAt();

        boolean getWithdrawn();
    }

    @Query(value = """
        SELECT f.id FROM feedback f WHERE f.workspace_id = :workspaceId AND f.review_id = :reviewId
          AND\s""" + TeamAudience.FEEDBACK_READABLE + """
        ORDER BY f.created_at DESC, f.id DESC
        """, nativeQuery = true)
    List<UUID> findFeedbackIdsOfReview(
            @Param("workspaceId") long workspaceId,
            @Param("reviewId") UUID reviewId,
            @Param("readableTeams") String readableTeams,
            @Param("endedReviews") String endedReviews);

    @Query(value = """
        SELECT b.feedback_id AS "feedbackId", b.result_id AS "resultId", b.problem_id AS "problemId"
        FROM feedback_basis b JOIN result r ON r.id = b.result_id AND r.workspace_id = b.workspace_id
        WHERE b.workspace_id = :workspaceId AND b.feedback_id IN (:feedbackIds) AND\s""" + TeamAudience.STAFF_RESULT + """
        GROUP BY b.feedback_id, b.result_id, b.problem_id
        ORDER BY b.feedback_id, min(b.ordinal), b.result_id, b.problem_id
        """, nativeQuery = true)
    List<BindingRow> findBindings(
            @Param("workspaceId") long workspaceId,
            @Param("feedbackIds") Collection<UUID> feedbackIds,
            @Param("readableTeams") String readableTeams,
            @Param("endedReviews") String endedReviews);

    interface BindingRow {
        UUID getFeedbackId();

        UUID getResultId();

        @Nullable
        UUID getProblemId();
    }
}
