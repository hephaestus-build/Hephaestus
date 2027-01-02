package de.tum.cit.aet.hephaestus.reviews.runs.checks.history;

import de.tum.cit.aet.hephaestus.reviews.checks.BoardAudience;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewWithholdings;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
public interface ProfileOverviewRepository extends Repository<ReviewCheck, UUID> {
    @Query(value = """
        SELECT r.practice_id AS "practiceId",min(r.recorded_at) AS "recordedAt" FROM review_check r
        WHERE r.workspace_id=:ws AND r.about_account_id=:account AND\s""" + BoardAudience.CHECK + """
        GROUP BY r.practice_id
        """, nativeQuery = true)
    List<FirstOpportunity> firstOpportunities(long ws, long account);

    String ATTEMPT = """
        SELECT q.id AS reviewId,q.item_id AS itemId,q.ordered_at AS orderedAt,q.status AS status
        FROM review q
        """;

    // Selection freezes the subject on the item. The requester can be someone else.
    String SUBJECT = """
        SELECT 1 FROM review_item m WHERE m.workspace_id=q.workspace_id AND m.review_id=q.id
          AND m.item_id=q.item_id AND EXISTS(SELECT 1 FROM public.review_people(m.workspace_id,m.review_id) a WHERE a.account_id=:account)
        """;

    String WITHOUT_CHECK = """
        WHERE q.workspace_id=:ws AND q.kind='ITEM' AND\s""" + BoardAudience.REVIEW_Q + """
          AND NOT EXISTS(SELECT 1 FROM review_check r WHERE r.workspace_id=q.workspace_id AND r.review_id=q.id
            AND r.about_account_id=:account)
        """;

    @Query(value = ATTEMPT + WITHOUT_CHECK + """
          AND q.completed_at IS NULL AND NOT q.cancel_requested
          AND EXISTS (""" + SUBJECT + """
            AND m.state='LISTED')
        ORDER BY q.ordered_at DESC,q.id DESC LIMIT 1
        """, nativeQuery = true)
    Optional<ReviewAttempt> activeReview(long ws, long account);

    /**
     * Read finished reviews in index order and stop at the first qualifying membership of each review.
     * A policy decision is no new attempt.
     */
    @Query(value = ATTEMPT + "CROSS JOIN LATERAL (" + SUBJECT + """
          AND m.state='WITHHELD' AND m.reason NOT IN (:deliberate) LIMIT 1
        ) stopped
        """ + WITHOUT_CHECK + """
          AND q.completed_at IS NOT NULL AND q.ordered_at>:since
        ORDER BY q.ordered_at DESC,q.id DESC LIMIT 1
        """, nativeQuery = true)
    Optional<ReviewAttempt> finishedWithoutChecks(long ws, long account, Instant since, Set<String> deliberate);

    /** A review in flight takes precedence, even if it started before the history window. */
    default Optional<ReviewAttempt> withoutChecks(long ws, long account, Instant since) {
        return activeReview(ws, account)
                .or(() -> finishedWithoutChecks(ws, account, since, ReviewWithholdings.DELIBERATE));
    }

    interface ReviewAttempt {
        UUID getReviewId();

        long getItemId();

        Instant getOrderedAt();

        String getStatus();
    }

    interface FirstOpportunity {
        long getPracticeId();

        Instant getRecordedAt();
    }
}
