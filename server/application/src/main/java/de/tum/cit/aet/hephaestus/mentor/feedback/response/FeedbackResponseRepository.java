package de.tum.cit.aet.hephaestus.mentor.feedback.response;

import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackAudience;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface FeedbackResponseRepository extends JpaRepository<FeedbackResponse, UUID> {

    @Modifying
    @Query(value = """
        INSERT INTO feedback_response (id, workspace_id, feedback_id, resolution, usefulness, comment, created_at)
        VALUES (:id, :workspaceId, :feedbackId, :resolution, :usefulness, :comment, clock_timestamp())
        """, nativeQuery = true)
    void append(
            @Param("id") UUID id,
            @Param("workspaceId") long workspaceId,
            @Param("feedbackId") UUID feedbackId,
            @Param("resolution") @Nullable String resolution,
            @Param("usefulness") @Nullable String usefulness,
            @Param("comment") @Nullable String comment);

    @Modifying
    @Query(value = """
        INSERT INTO feedback_response
            (id, workspace_id, feedback_id, resolution, usefulness, comment, created_at,
             answer_id, answered_at, rated_at, rating_note)
        VALUES (:id, :workspaceId, :feedbackId, :resolution, :usefulness, :comment, clock_timestamp(),
                :answerId,
                CASE WHEN :answerChanged THEN clock_timestamp() ELSE CAST(:answeredAt AS timestamptz) END,
                CASE WHEN :ratingChanged THEN clock_timestamp() ELSE CAST(:ratedAt AS timestamptz) END,
                :ratingNote)
        """, nativeQuery = true)
    void appendActs(
            UUID id,
            long workspaceId,
            UUID feedbackId,
            @Nullable String resolution,
            @Nullable String usefulness,
            @Nullable String comment,
            @Nullable UUID answerId,
            @Nullable Instant answeredAt,
            boolean answerChanged,
            @Nullable Instant ratedAt,
            boolean ratingChanged,
            @Nullable String ratingNote);

    Optional<FeedbackResponse> findByIdAndWorkspaceId(UUID id, long workspaceId);

    @Query(value = """
        SELECT * FROM feedback_response WHERE workspace_id = :workspaceId AND feedback_id = :feedbackId
         ORDER BY created_at DESC, id::text DESC LIMIT 1
        """, nativeQuery = true)
    Optional<FeedbackResponse> findCurrent(
            @Param("workspaceId") long workspaceId, @Param("feedbackId") UUID feedbackId);

    @Query(value = """
        SELECT * FROM feedback_response
         WHERE workspace_id = :workspaceId AND feedback_id = :feedbackId AND created_at < :asOf
         ORDER BY created_at DESC, id::text DESC LIMIT 1
        """, nativeQuery = true)
    Optional<FeedbackResponse> findCurrentBefore(
            @Param("workspaceId") long workspaceId, @Param("feedbackId") UUID feedbackId, @Param("asOf") Instant asOf);

    @Query(value = """
        SELECT DISTINCT ON (r.feedback_id) r.* FROM feedback_response r
         WHERE r.workspace_id = :workspaceId AND r.feedback_id IN (:feedbackIds)
         ORDER BY r.feedback_id, r.created_at DESC, r.id::text DESC
        """, nativeQuery = true)
    List<FeedbackResponse> findCurrentForFeedbackIds(
            @Param("workspaceId") long workspaceId, @Param("feedbackIds") Collection<UUID> feedbackIds);

    @Query(value = """
        SELECT DISTINCT ON (r.feedback_id) r.* FROM feedback_response r
        JOIN feedback f ON f.workspace_id = r.workspace_id AND f.id = r.feedback_id
        JOIN feedback successor ON successor.workspace_id = r.workspace_id AND successor.replaces_id = r.feedback_id
        WHERE r.workspace_id = :workspaceId AND r.feedback_id IN (:feedbackIds)
          AND r.created_at < successor.created_at
          AND f.destination = 'PRACTICE_PAGE' AND f.state = 'REPLACED' AND\s""" + FeedbackAudience.SHOWN + """
        ORDER BY r.feedback_id, r.created_at DESC, r.id DESC
        """, nativeQuery = true)
    List<FeedbackResponse> findAtReplacement(long workspaceId, Collection<UUID> feedbackIds);

    /** When the developer first marked each feedback addressed or not applicable, at or before {@code until}. */
    @Query(value = """
        SELECT feedback_id AS feedbackId,min(created_at) AS createdAt FROM feedback_response
        WHERE workspace_id=:ws AND feedback_id IN (:ids) AND resolution IN ('ADDRESSED','NOT_APPLICABLE')
          AND created_at<=:until GROUP BY feedback_id
        """, nativeQuery = true)
    List<AddressedFeedback> addressed(long ws, Collection<UUID> ids, Instant until);

    interface AddressedFeedback {
        UUID getFeedbackId();

        Instant getCreatedAt();
    }
}
