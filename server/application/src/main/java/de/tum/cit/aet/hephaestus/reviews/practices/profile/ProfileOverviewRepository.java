package de.tum.cit.aet.hephaestus.reviews.practices.profile;

import de.tum.cit.aet.hephaestus.reviews.practices.model.Result;
import de.tum.cit.aet.hephaestus.reviews.practices.review.TeamAudience;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewWithholdings;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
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

    String ATTEMPT = """
        SELECT q.id AS reviewId,q.item_id AS itemId,q.ordered_at AS orderedAt,q.status AS status
        FROM review q
        """;

    // Selection freezes the subject on the item. The requester can be someone else.
    String SUBJECT = """
        SELECT 1 FROM review_item m WHERE m.workspace_id=q.workspace_id AND m.review_id=q.id
          AND m.item_id=q.item_id AND m.detail->>'developerId'=CAST(:account AS text)
        """;

    String WITHOUT_RESULT = """
        WHERE q.workspace_id=:ws AND q.kind='ITEM' AND q.origin<>'TRIAL' AND q.""" + TeamAudience.REVIEW + """
          AND NOT EXISTS(SELECT 1 FROM result r WHERE r.workspace_id=q.workspace_id AND r.review_id=q.id
            AND r.person_account_id=:account)
        """;

    @Query(value = ATTEMPT + WITHOUT_RESULT + """
          AND q.completed_at IS NULL AND NOT q.cancel_requested
          AND EXISTS (""" + SUBJECT + """
            AND m.state='LISTED')
        ORDER BY q.ordered_at DESC,q.id DESC LIMIT 1
        """, nativeQuery = true)
    Optional<ReviewAttempt> activeReview(long ws, long account);

    /**
     * Read finished reviews in index order and stop at the first qualifying membership of each review.
     * A policy decision or a reused result is no new attempt.
     */
    @Query(value = ATTEMPT + "CROSS JOIN LATERAL (" + SUBJECT + """
          AND m.state='WITHHELD' AND m.reason NOT IN (:deliberate) LIMIT 1
        ) stopped
        """ + WITHOUT_RESULT + """
          AND q.completed_at IS NOT NULL AND q.ordered_at>:since
        ORDER BY q.ordered_at DESC,q.id DESC LIMIT 1
        """, nativeQuery = true)
    Optional<ReviewAttempt> finishedWithoutObservations(long ws, long account, Instant since, Set<String> deliberate);

    /** A review in flight takes precedence, even if it started before the history window. */
    default Optional<ReviewAttempt> withoutObservations(long ws, long account, Instant since) {
        return activeReview(ws, account)
                .or(() -> finishedWithoutObservations(ws, account, since, ReviewWithholdings.DELIBERATE));
    }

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
