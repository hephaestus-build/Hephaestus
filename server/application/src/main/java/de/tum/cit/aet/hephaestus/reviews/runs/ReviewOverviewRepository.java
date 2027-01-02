package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.reviews.checks.BoardAudience;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.runs.model.Review;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * The Overview counts only checks that the reader can open ({@link BoardAudience#STAFF_CHECK}). Readers compare overlapping windows, so a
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

    @Query(value = """
        SELECT r.practice_id AS practiceId, r.outcome, count(*) AS count, count(DISTINCT r.review_id) AS reviews
        FROM review_check r
        WHERE r.workspace_id=:ws AND r.recorded_at>=:from AND r.recorded_at<:to AND\s""" + BoardAudience.STAFF_CHECK + """
        GROUP BY GROUPING SETS ((r.practice_id,r.outcome),(r.outcome))
        """, nativeQuery = true)
    List<OutcomeCount> outcomes(long ws, Instant from, Instant to);

    @Query(value = """
          WITH checks AS (
            SELECT r.practice_id,r.review_id,
              EXISTS (SELECT 1 FROM check_mark m WHERE m.workspace_id=r.workspace_id AND m.check_id=r.id
                      AND m.kind='INCORRECT' AND m.removed_at IS NULL) AS marked
            FROM review_check r
            WHERE r.workspace_id=:ws AND r.recorded_at>=:from AND r.recorded_at<:to AND\s""" + BoardAudience.STAFF_CHECK + """
          )
          SELECT practice_id AS practiceId,count(*) FILTER(WHERE marked) AS count,
            count(DISTINCT review_id) FILTER(WHERE marked) AS reviews,
            count(DISTINCT review_id) FILTER(WHERE NOT marked) AS unmarkedReviews
          FROM checks
          GROUP BY GROUPING SETS ((practice_id),())
          HAVING bool_or(marked) OR GROUPING(practice_id)=1
          """, nativeQuery = true)
    List<MarkedCount> incorrect(long ws, Instant from, Instant to);

    /** A hidden review counts in the window of its UTC day, as the review list filters it (ADR 0125 decision 14). */
    @Query(
            value = "SELECT q.status AS status,count(*) AS count FROM review q WHERE q.workspace_id=:ws" + " AND q."
                    + ReviewRepository.REVIEWED_WORK + " AND " + BoardAudience.REVIEW_LISTED_IN_WINDOW + " GROUP BY 1",
            nativeQuery = true)
    List<StatusCount> statuses(long ws, Instant from, Instant to);

    /** The range total covers staff checks alone, even when feedback brings other reviews into a practice. */
    @Query(value = """
        SELECT count(DISTINCT r.review_id) FROM review_check r
        WHERE r.workspace_id=:ws AND r.recorded_at>=:from AND r.recorded_at<:to AND\s""" + BoardAudience.STAFF_CHECK, nativeQuery = true)
    int checkReviews(long ws, Instant from, Instant to);

    @Query(
            value = """
                    WITH dates AS (
                      SELECT 'REVIEW' AS kind,q.id AS review_id,\s""" + BoardAudience.REVIEW_LISTED_AT + """
                    AS at FROM review q WHERE q.workspace_id=:ws AND q.""" + ReviewRepository.REVIEWED_WORK + " AND "
                    + BoardAudience.REVIEW_LISTED_IN_WINDOW + """

                    UNION ALL SELECT 'CHECK',r.review_id,r.recorded_at FROM review_check r WHERE r.workspace_id=:ws
                      AND r.recorded_at>=:from AND r.recorded_at<:to AND\s""" + BoardAudience.STAFF_CHECK + """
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
        Long getPracticeId();

        CheckOutcome getOutcome();

        int getCount();

        int getReviews();
    }

    interface MarkedCount {
        @Nullable
        Long getPracticeId();

        int getCount();

        int getReviews();

        int getUnmarkedReviews();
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
