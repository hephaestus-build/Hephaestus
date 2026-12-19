package de.tum.cit.aet.hephaestus.reviews.practices.profile;

import de.tum.cit.aet.hephaestus.reviews.practices.model.Result;
import de.tum.cit.aet.hephaestus.reviews.practices.review.TeamAudience;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

public interface ProfileOverviewRepository extends Repository<Result, UUID> {
    @Query(value = """
        SELECT p.slug,min(r.recorded_at) AS recordedAt FROM result r JOIN practice p ON p.id=r.practice_id
          AND p.workspace_id=r.workspace_id WHERE r.workspace_id=:ws AND r.person_account_id=:account
          AND\s""" + TeamAudience.RESULT + """
        GROUP BY p.slug
        """, nativeQuery = true)
    List<FirstOpportunity> firstOpportunities(long ws, long account);

    /**
     * A review in flight takes precedence. Otherwise show the latest finished attempt. Only the subject
     * frozen on the work can see it here, even when somebody else requested the review.
     */
    @Query(value = """
        SELECT q.id AS reviewId,q.item_id AS itemId,q.ordered_at AS orderedAt,q.status AS status
        FROM review q WHERE q.workspace_id=:ws AND q.kind='ITEM' AND q.origin<>'TRIAL' AND q.""" + TeamAudience.REVIEW + """
          AND ((q.completed_at IS NULL AND NOT q.cancel_requested)
            OR (q.completed_at IS NOT NULL AND q.ordered_at>:lastObservation))
          AND EXISTS(SELECT 1 FROM review_item m WHERE m.workspace_id=q.workspace_id AND m.review_id=q.id
            AND (m.state='LISTED' OR q.completed_at IS NOT NULL)
            AND m.item_id=q.item_id AND m.detail->>'developerId'=CAST(:account AS text))
          AND NOT EXISTS(SELECT 1 FROM result r WHERE r.workspace_id=q.workspace_id AND r.review_id=q.id
            AND r.person_account_id=:account)
        ORDER BY (q.completed_at IS NULL) DESC,q.ordered_at DESC,q.id DESC LIMIT 1
        """, nativeQuery = true)
    Optional<ReviewAttempt> withoutObservations(long ws, long account, Instant lastObservation);

    interface ReviewAttempt {
        UUID getReviewId();

        long getItemId();

        Instant getOrderedAt();

        String getStatus();
    }

    interface FirstOpportunity {
        String getSlug();

        Instant getRecordedAt();
    }
}
