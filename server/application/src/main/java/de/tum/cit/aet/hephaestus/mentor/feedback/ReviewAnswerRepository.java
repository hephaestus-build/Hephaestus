package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAnswers;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

interface ReviewAnswerRepository extends Repository<Feedback, UUID>, ReviewAnswers {

    // Select the latest answer before checking visibility, as FeedbackReadService.detail does.
    @Override
    @Query(value = """
        SELECT DISTINCT b.result_id AS "resultId", f.id AS "feedbackId"
        FROM text_source b JOIN feedback f ON f.workspace_id=b.workspace_id AND f.id=b.feedback_id
        JOIN LATERAL (
          SELECT a.resolution, a.usefulness, a.comment IS NOT NULL AS has_comment, a.admins_may_read FROM feedback_response a
          WHERE a.workspace_id=f.workspace_id AND a.feedback_id=f.id
          ORDER BY a.created_at DESC, a.id::text DESC LIMIT 1
        ) answer ON true
        WHERE b.workspace_id=:workspaceId AND b.result_id IN (:resultIds)
          AND answer.admins_may_read AND (answer.resolution IS NOT NULL OR answer.usefulness IS NOT NULL OR answer.has_comment)
          AND (:signal='ANSWERED' OR answer.resolution=:signal OR answer.usefulness=:signal)
          AND\s""" + FeedbackAudience.READABLE + " ORDER BY b.result_id,f.id LIMIT :limit", nativeQuery = true)
    List<Link> matching(long workspaceId, Collection<UUID> resultIds, String signal, int limit);
}
