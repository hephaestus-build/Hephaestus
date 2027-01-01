package de.tum.cit.aet.hephaestus.mentoring.feedback.response;

import de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackAudience;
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
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
public interface FeedbackResponseRepository extends JpaRepository<FeedbackResponse, UUID> {

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        INSERT INTO feedback_response (id, workspace_id, feedback_id, resolution, usefulness, comment, admins_may_read, created_at)
        VALUES (:id, :workspaceId, :feedbackId, :resolution, :usefulness, :comment, :adminsMayRead, clock_timestamp())
        """, nativeQuery = true)
    void append(
            @Param("id") UUID id,
            @Param("workspaceId") long workspaceId,
            @Param("feedbackId") UUID feedbackId,
            @Param("resolution") @Nullable String resolution,
            @Param("usefulness") @Nullable String usefulness,
            @Param("comment") @Nullable String comment,
            @Param("adminsMayRead") boolean adminsMayRead);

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
