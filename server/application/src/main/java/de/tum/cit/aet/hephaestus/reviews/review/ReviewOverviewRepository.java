package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/**
 * The Overview counts only observations that the reader can open ({@link BoardAudience#STAFF_RESULT}). Readers compare overlapping windows, so a
 * personal observation in a figure would give away its outcome (ADR 0167, update of 2026-12-22).
 */
public interface ReviewOverviewRepository extends Repository<Review, UUID> {
    /** The first review's time, a hidden review's as its UTC day, as the lists sort it (ADR 0125 decision 14). */
    @Query(
            value = "SELECT min(" + BoardAudience.REVIEW_LISTED_AT + ") FROM review q WHERE q.workspace_id=:ws"
                    + " AND q." + ReviewRepository.REVIEWED_WORK,
            nativeQuery = true)
    Optional<Instant> first(long ws);

    @Query(value = """
        SELECT r.practice_id AS practiceId, r.outcome, count(*) AS count, count(DISTINCT r.review_id) AS reviews
        FROM result r
        WHERE r.workspace_id=:ws AND r.recorded_at>=:from AND r.recorded_at<:to AND\s""" + BoardAudience.STAFF_RESULT + """
        GROUP BY GROUPING SETS ((r.practice_id,r.outcome),(r.outcome))
        """, nativeQuery = true)
    List<OutcomeCount> outcomes(long ws, Instant from, Instant to);

    @Query(value = """
          WITH observations AS (
            SELECT r.practice_id,r.review_id,
              EXISTS (SELECT 1 FROM result_mark m WHERE m.workspace_id=r.workspace_id AND m.result_id=r.id
                      AND m.kind='INCORRECT' AND m.removed_at IS NULL) AS marked
            FROM result r
            WHERE r.workspace_id=:ws AND r.recorded_at>=:from AND r.recorded_at<:to AND\s""" + BoardAudience.STAFF_RESULT + """
          )
          SELECT practice_id AS practiceId,count(*) FILTER(WHERE marked) AS count,
            count(DISTINCT review_id) FILTER(WHERE marked) AS reviews,
            count(DISTINCT review_id) FILTER(WHERE NOT marked) AS unmarkedReviews
          FROM observations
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

    /** The same review can contribute both an observation and feedback, also on different days. */
    @Query(value = """
        WITH observations AS (
          SELECT r.practice_id,r.review_id FROM result r
          WHERE r.workspace_id=:ws AND r.recorded_at>=:from AND r.recorded_at<:to AND\s""" + BoardAudience.STAFF_RESULT + """
        )
        SELECT CAST(NULL AS bigint) AS practiceId, count(DISTINCT review_id) AS reviews FROM observations
        UNION ALL
        SELECT practice_id, count(DISTINCT review_id) FROM (
          SELECT practice_id,review_id FROM observations
          UNION ALL
          SELECT practice_id,review_id FROM unnest(CAST(:practiceIds AS bigint[]),CAST(:reviewIds AS uuid[])) AS f(practice_id,review_id)
        ) parts GROUP BY practice_id
        """, nativeQuery = true)
    List<CellReviews> cellReviews(long ws, Instant from, Instant to, Long[] practiceIds, UUID[] reviewIds);

    @Query(
            value = """
                    WITH dates AS (
                      SELECT 'REVIEW' AS kind,q.id AS review_id,\s""" + BoardAudience.REVIEW_LISTED_AT + """
                    AS at FROM review q WHERE q.workspace_id=:ws AND q.""" + ReviewRepository.REVIEWED_WORK + " AND "
                    + BoardAudience.REVIEW_LISTED_IN_WINDOW + """

                    UNION ALL SELECT 'RESULT',r.review_id,r.recorded_at FROM result r WHERE r.workspace_id=:ws
                      AND r.recorded_at>=:from AND r.recorded_at<:to AND\s""" + BoardAudience.STAFF_RESULT + """
                    ), cells AS (
                    SELECT kind,review_id,0 AS pieces,width_bucket(CAST(extract(epoch FROM at) AS float8), CAST(:starts AS float8[])) AS bucket FROM dates
                    UNION ALL
                    SELECT 'FEEDBACK',review_id,pieces,bucket FROM unnest(CAST(:#{#feedback.reviews()} AS uuid[]),
                      CAST(:#{#feedback.pieces()} AS int[]),CAST(:#{#feedback.buckets()} AS int[])) AS f(review_id,pieces,bucket)
                    )
                    SELECT bucket,count(DISTINCT review_id) AS cellReviews,
                      count(*) FILTER(WHERE kind='REVIEW') AS reviews,
                      count(*) FILTER(WHERE kind='RESULT') AS results,
                      count(DISTINCT review_id) FILTER(WHERE kind='RESULT') AS resultReviews,
                      sum(pieces) AS feedback,
                      count(*) FILTER(WHERE kind='FEEDBACK') AS feedbackReviews
                    FROM cells GROUP BY bucket
                    """,
            nativeQuery = true)
    List<BucketCount> buckets(long ws, Instant from, Instant to, Long[] starts, FeedbackBuckets feedback);

    /** Keep the columns of the same PostgreSQL unnest in the same order. */
    record FeedbackBuckets(UUID[] reviews, Integer[] pieces, Integer[] buckets) {
        public FeedbackBuckets(List<ReviewFeedbackCounts.BucketReview> rows) {
            this(
                    rows.stream()
                            .map(ReviewFeedbackCounts.BucketReview::reviewId)
                            .toArray(UUID[]::new),
                    rows.stream().map(ReviewFeedbackCounts.BucketReview::pieces).toArray(Integer[]::new),
                    rows.stream().map(ReviewFeedbackCounts.BucketReview::bucket).toArray(Integer[]::new));
        }
    }

    interface OutcomeCount {
        @Nullable
        Long getPracticeId();

        ResultOutcome getOutcome();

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

    interface CellReviews {
        @Nullable
        Long getPracticeId();

        int getReviews();
    }

    interface BucketCount {
        int getBucket();

        int getReviews();

        int getResults();

        int getResultReviews();

        int getCellReviews();

        int getFeedback();

        int getFeedbackReviews();
    }
}
