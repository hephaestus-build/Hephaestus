package de.tum.cit.aet.hephaestus.reviews.checks;

import de.tum.cit.aet.hephaestus.reviews.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.review.BoardAudience;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.modulith.NamedInterface;
import org.springframework.transaction.annotation.Transactional;

@NamedInterface(name = "check", propagate = false)
@Transactional(readOnly = true)
public interface CheckCommunicationRepository extends Repository<ReviewCheck, UUID> {
    String SHARED = """
        FROM finding f
        JOIN review_check r ON r.workspace_id=f.workspace_id AND r.id=f.check_id
        JOIN feedback_plan p ON p.workspace_id=f.workspace_id AND p.finding_id=f.id
            AND p.problem_id=f.problem_id AND p.item_id=r.item_id
        WHERE f.workspace_id=:ws AND p.place='WORK'
          AND p.state='SAID' AND p.receipt IS NOT NULL AND p.delivered_at IS NOT NULL
          AND\s""" + BoardAudience.STAFF_CHECK;

    @Query(value = "SELECT DISTINCT f.check_id " + SHARED + " AND f.id=:id", nativeQuery = true)
    Optional<UUID> checkOf(long ws, UUID id);

    @Query(value = """
        SELECT f.id, f.check_id AS checkId, f.problem_id AS problemId,
               max(p.delivered_at) AS deliveredAt, bool_and(p.took_back) AS withdrawn
        """ + SHARED + """
         AND f.check_id IN (:ids)
        GROUP BY f.id, f.check_id, f.problem_id ORDER BY deliveredAt DESC, f.id
        """, nativeQuery = true)
    List<BoundFeedback> boundFeedback(long ws, Collection<UUID> ids);

    // A private or cleared answer supersedes an earlier answer that staff could read.
    @Query(value = """
        SELECT DISTINCT f.check_id AS checkId, f.id AS findingId
        """ + SHARED + """
         AND f.check_id IN (:ids)
         AND EXISTS (
             SELECT 1 FROM (
                 SELECT a.resolution, a.usefulness, a.comment IS NOT NULL AS commented, a.admins_may_read
                 FROM feedback_response a
                 WHERE a.workspace_id=f.workspace_id AND a.feedback_id=f.id
                 ORDER BY a.created_at DESC, a.id::text DESC LIMIT 1
             ) answer
             WHERE answer.admins_may_read
               AND (answer.resolution IS NOT NULL OR answer.usefulness IS NOT NULL OR answer.commented)
               AND (:signal='ANSWERED' OR answer.resolution=:signal OR answer.usefulness=:signal)
         )
        ORDER BY f.check_id, f.id
        """, nativeQuery = true)
    List<Answer> matchingAnswers(long ws, Collection<UUID> ids, String signal, Pageable page);

    interface Answer {
        UUID getCheckId();

        UUID getFindingId();
    }

    interface BoundFeedback {
        UUID getId();

        UUID getCheckId();

        UUID getProblemId();

        Instant getDeliveredAt();

        boolean getWithdrawn();
    }
}
