package de.tum.cit.aet.hephaestus.reviews.check;

import de.tum.cit.aet.hephaestus.reviews.review.BoardAudience;
import de.tum.cit.aet.hephaestus.reviews.model.ReviewCheck;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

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

    interface BoundFeedback {
        UUID getId();

        UUID getCheckId();

        UUID getProblemId();

        Instant getDeliveredAt();

        boolean getWithdrawn();
    }
}
