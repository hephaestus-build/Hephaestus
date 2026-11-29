package de.tum.cit.aet.hephaestus.practices.feedback.response;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface FeedbackResponseRepository extends JpaRepository<FeedbackResponse, UUID> {

    @Query(value = """
        SELECT * FROM feedback_response WHERE workspace_id = :workspaceId AND feedback_id = :feedbackId
         ORDER BY created_at DESC, id::text DESC LIMIT 1
        """, nativeQuery = true)
    Optional<FeedbackResponse> findCurrent(
            @Param("workspaceId") long workspaceId, @Param("feedbackId") UUID feedbackId);

    @Query(value = """
        SELECT DISTINCT ON (r.feedback_id) r.* FROM feedback_response r
         WHERE r.workspace_id = :workspaceId AND r.feedback_id IN (:feedbackIds)
         ORDER BY r.feedback_id, r.created_at DESC, r.id::text DESC
        """, nativeQuery = true)
    List<FeedbackResponse> findCurrentForFeedbackIds(
            @Param("workspaceId") long workspaceId, @Param("feedbackIds") Collection<UUID> feedbackIds);
}
