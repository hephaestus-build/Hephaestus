package de.tum.cit.aet.hephaestus.reviews.history;

import de.tum.cit.aet.hephaestus.reviews.checks.BoardAudience;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.OwnChecks.Outcome;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRepository;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * Only answers from operational reviews contribute to these figures. Readers compare overlapping windows, so a
 * personal check in a figure would give away its outcome (ADR 0167, update of 2026-12-22).
 */
@Transactional(readOnly = true)
public interface ReviewOverviewRepository extends Repository<Review, UUID> {
    /** The first review's time, a hidden review's as its UTC day, as the lists sort it (ADR 0125 decision 14). */
    @Query(
            value = "SELECT min(" + BoardAudience.REVIEW_LISTED_AT + ") FROM review q WHERE q.workspace_id=:ws"
                    + " AND q." + ReviewRepository.REVIEWED_WORK,
            nativeQuery = true)
    Optional<Instant> first(long ws);

    String ANSWERS = """
        FROM reviews.review_check c
        JOIN public.review v ON v.workspace_id=c.workspace_id AND v.id=c.review_id
          AND v.kind='ITEM' AND v.audience='OPERATIONAL'
        WHERE c.workspace_id=:ws AND c.recorded_at>=:from AND c.recorded_at<:to AND\s""" + ItemQuestions.VISIBLE_ANSWER;

    /** One row for the whole window and one for each distinct practice of this version of the question. */
    String BY_PRACTICE = """
        CROSS JOIN LATERAL (
          SELECT CAST(NULL AS text) AS key
          UNION
          SELECT e.key FROM public.learning_entry_view e JOIN (
            SELECT b.learning_entry_id FROM reviews.criterion_basis b
              WHERE b.workspace_id=a.workspace_id AND b.criterion_version_id=a.criterion_version_id
            UNION ALL
            SELECT l.learning_entry_id FROM reviews.criterion_learning l
              WHERE l.workspace_id=a.workspace_id AND l.criterion_version_id=a.criterion_version_id
          ) related ON related.learning_entry_id=e.id
          WHERE e.workspace_id=a.workspace_id AND e.type='PRACTICE'
        ) practice
        """;

    @Query(value = """
        WITH answers AS (
            SELECT c.workspace_id,c.criterion_version_id,c.review_id,c.status,c.option_key
        """ + ANSWERS + """
        )
        SELECT practice.key AS practiceKey,
          CASE WHEN a.status='ANSWERED' THEN coalesce(o.interpretation,a.status) ELSE a.status END AS outcome,
          count(*) AS count,count(DISTINCT a.review_id) AS reviews
        FROM answers a LEFT JOIN reviews.answer_option o ON o.workspace_id=a.workspace_id
          AND o.criterion_version_id=a.criterion_version_id AND o.key=a.option_key
        """ + BY_PRACTICE + " GROUP BY 1,2", nativeQuery = true)
    List<OutcomeCount> outcomes(long ws, Instant from, Instant to);

    @Query(
            value = """
        WITH answers AS (
            SELECT c.workspace_id,c.criterion_version_id,c.review_id,
              EXISTS (SELECT FROM reviews.dispute d WHERE d.workspace_id=c.workspace_id AND d.check_id=c.id
                AND d.decision IS NULL) AS disputed
        """ + ANSWERS + """
        )
        SELECT practice.key AS practiceKey,count(*) FILTER (WHERE a.disputed) AS count,
          count(DISTINCT a.review_id) FILTER (WHERE a.disputed) AS reviews,
          count(DISTINCT a.review_id) FILTER (WHERE NOT a.disputed) AS undisputedReviews
        FROM answers a
        """ + BY_PRACTICE
                    + " GROUP BY 1 HAVING bool_or(a.disputed) OR practice.key IS NULL",
            nativeQuery = true)
    List<DisputedCount> disputed(long ws, Instant from, Instant to);

    /** A hidden review counts in the window of its UTC day, as the review list filters it (ADR 0125 decision 14). */
    @Query(
            value = "SELECT q.status AS status,count(*) AS count FROM review q WHERE q.workspace_id=:ws" + " AND q."
                    + ReviewRepository.REVIEWED_WORK + " AND " + BoardAudience.REVIEW_LISTED_IN_WINDOW + " GROUP BY 1",
            nativeQuery = true)
    List<StatusCount> statuses(long ws, Instant from, Instant to);

    /** The range total covers staff checks alone, even when feedback brings other reviews into a practice. */
    @Query(value = "SELECT count(DISTINCT c.review_id) " + ANSWERS, nativeQuery = true)
    int checkReviews(long ws, Instant from, Instant to);

    @Query(
            value = """
                    WITH dates AS (
                      SELECT 'REVIEW' AS kind,q.id AS review_id,\s""" + BoardAudience.REVIEW_LISTED_AT + """
                    AS at FROM review q WHERE q.workspace_id=:ws AND q.""" + ReviewRepository.REVIEWED_WORK + " AND "
                    + BoardAudience.REVIEW_LISTED_IN_WINDOW + """

                    UNION ALL SELECT 'CHECK',c.review_id,c.recorded_at\s""" + ANSWERS + """
                    ), cells AS (
                    SELECT kind,review_id,width_bucket(CAST(extract(epoch FROM at) AS float8), CAST(:starts AS float8[])) AS bucket FROM dates
                    UNION ALL
                    SELECT 'FEEDBACK',review_id,bucket FROM unnest(CAST(:feedbackReviews AS uuid[]),
                      CAST(:buckets AS int[])) AS f(review_id,bucket)
                    )
                    SELECT bucket,count(DISTINCT review_id) AS cellReviews,
                      count(*) FILTER(WHERE kind='REVIEW') AS reviews,
                      count(*) FILTER(WHERE kind='CHECK') AS checks,
                      count(DISTINCT review_id) FILTER(WHERE kind='CHECK') AS checkReviews,
                      count(*) FILTER(WHERE kind='FEEDBACK') AS feedbackReviews
                    FROM cells GROUP BY bucket
                    """,
            nativeQuery = true)
    List<BucketCount> buckets(
            long ws, Instant from, Instant to, Long[] starts, UUID[] feedbackReviews, Integer[] buckets);

    interface OutcomeCount {
        @Nullable
        String getPracticeKey();

        Outcome getOutcome();

        int getCount();

        int getReviews();
    }

    interface DisputedCount {
        @Nullable
        String getPracticeKey();

        int getCount();

        int getReviews();

        int getUndisputedReviews();
    }

    interface StatusCount {
        ReviewStatus getStatus();

        int getCount();
    }

    interface BucketCount {
        int getBucket();

        int getReviews();

        int getChecks();

        int getCheckReviews();

        int getCellReviews();

        int getFeedbackReviews();
    }
}
