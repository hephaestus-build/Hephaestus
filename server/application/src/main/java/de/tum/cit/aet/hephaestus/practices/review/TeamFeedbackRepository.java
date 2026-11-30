package de.tum.cit.aet.hephaestus.practices.review;

import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

public interface TeamFeedbackRepository extends Repository<TeamFeedback, UUID> {
    /** @return 1 when this call recorded the outcome, 0 when the review already has one */
    @Modifying
    @Query(
            value = "INSERT INTO team_feedback(review_id, workspace_id, state, stop_reason)"
                    + " VALUES (:reviewId, :workspaceId, :state, CAST(:reason AS varchar))"
                    + " ON CONFLICT (review_id) DO NOTHING",
            nativeQuery = true)
    int insert(
            @Param("workspaceId") long workspaceId,
            @Param("reviewId") UUID reviewId,
            @Param("state") String state,
            @Param("reason") @Nullable String reason);

    /** The review, locked for its key as the insert's reference check locks it, or nothing while that waits. */
    @Query(
            value = "SELECT id FROM review WHERE id = :reviewId AND workspace_id = :workspaceId"
                    + " FOR KEY SHARE SKIP LOCKED",
            nativeQuery = true)
    Optional<UUID> tryHoldReview(@Param("workspaceId") long workspaceId, @Param("reviewId") UUID reviewId);

    /** The recorded outcome of one review. */
    record Outcome(TeamFeedbackState state, @Nullable String stopReason) {}

    @Query("SELECT new de.tum.cit.aet.hephaestus.practices.review.TeamFeedbackRepository$Outcome(f.state, f.stopReason)"
            + " FROM TeamFeedback f WHERE f.reviewId = :reviewId AND f.workspaceId = :workspaceId")
    Optional<Outcome> findOutcome(@Param("workspaceId") long workspaceId, @Param("reviewId") UUID reviewId);
}
