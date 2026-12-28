package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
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
 * The counts of the Overview. Observations, and the practice of a piece of feedback, count only where the reader can
 * open the observation behind them ({@link TeamAudience#STAFF_RESULT}). Readers compare overlapping windows, so a
 * personal observation in a figure would give away its outcome (ADR 0167, update of 2026-12-22).
 */
public interface ReviewOverviewRepository extends Repository<Review, UUID> {
    /** The first review's time, a hidden review's as its UTC day, as the lists sort it (ADR 0125 decision 14). */
    @Query(
            value = "SELECT min(" + TeamAudience.REVIEW_LISTED_AT + ") FROM review q WHERE q.workspace_id=:ws"
                    + " AND q." + ReviewRepository.REVIEWED_WORK,
            nativeQuery = true)
    Optional<Instant> first(long ws, String readableTeams);

    @Query(
            value = "SELECT count(*) AS total, max(" + TeamAudience.REVIEW_LISTED_AT
                    + ") AS latest FROM review q WHERE q.workspace_id=:ws AND q." + ReviewRepository.REVIEWED_WORK
                    + " AND " + TeamAudience.REVIEW_LISTED_IN_WINDOW,
            nativeQuery = true)
    RecentReviews recent(long ws, Instant from, Instant to, String readableTeams);

    interface RecentReviews {
        long getTotal();

        @Nullable
        Instant getLatest();
    }

    @Query(value = """
        SELECT r.practice_id AS practiceId, r.outcome, count(*) AS count, count(DISTINCT r.review_id) AS reviews
        FROM result r
        WHERE r.workspace_id=:ws AND r.recorded_at>=:from AND r.recorded_at<:to AND\s""" + TeamAudience.STAFF_RESULT + """
        GROUP BY GROUPING SETS ((r.practice_id,r.outcome),(r.outcome))
        """, nativeQuery = true)
    List<OutcomeCount> outcomes(long ws, Instant from, Instant to, String readableTeams, String endedReviews);

    @Query(
            value = """
                WITH pieces AS (SELECT DISTINCT f.id,f.state,f.review_id,r.practice_id FROM feedback f
                  JOIN text_source b ON b.workspace_id=f.workspace_id AND b.feedback_id=f.id
                  JOIN result r ON r.workspace_id=b.workspace_id AND r.id=b.result_id
                  WHERE f.workspace_id=:ws AND f.created_at>=:from AND f.created_at<:to AND\s""" + TeamAudience.FEEDBACK_READABLE + " AND " + TeamAudience.STAFF_RESULT + """
                )
                SELECT practice_id AS practiceId,state,count(*) AS count,count(DISTINCT review_id) AS reviews
                FROM pieces GROUP BY practice_id,state
                UNION ALL
                SELECT NULL AS practiceId,f.state,count(*) AS count,count(DISTINCT f.review_id) AS reviews FROM feedback f
                WHERE f.workspace_id=:ws AND f.created_at>=:from AND f.created_at<:to AND\s"""
                    + TeamAudience.FEEDBACK_READABLE + """
                GROUP BY f.state
                """,
            nativeQuery = true)
    List<FeedbackCount> feedback(long ws, Instant from, Instant to, String readableTeams, String endedReviews);

    @Query(value = """
          WITH observations AS (
            SELECT r.practice_id,r.review_id,
              EXISTS (SELECT 1 FROM result_mark m WHERE m.workspace_id=r.workspace_id AND m.result_id=r.id
                      AND m.kind='INCORRECT' AND m.removed_at IS NULL) AS marked
            FROM result r
            WHERE r.workspace_id=:ws AND r.recorded_at>=:from AND r.recorded_at<:to AND\s""" + TeamAudience.STAFF_RESULT + """
          )
          SELECT practice_id AS practiceId,count(*) FILTER(WHERE marked) AS count,
            count(DISTINCT review_id) FILTER(WHERE marked) AS reviews,
            count(DISTINCT review_id) FILTER(WHERE NOT marked) AS unmarkedReviews
          FROM observations
          GROUP BY GROUPING SETS ((practice_id),())
          HAVING bool_or(marked) OR GROUPING(practice_id)=1
          """, nativeQuery = true)
    List<MarkedCount> incorrect(long ws, Instant from, Instant to, String readableTeams, String endedReviews);

    /** A hidden review counts in the window of its UTC day, as the review list filters it (ADR 0125 decision 14). */
    @Query(
            value = "SELECT q.status AS status,count(*) AS count FROM review q WHERE q.workspace_id=:ws" + " AND q."
                    + ReviewRepository.REVIEWED_WORK + " AND " + TeamAudience.REVIEW_LISTED_IN_WINDOW + " GROUP BY 1",
            nativeQuery = true)
    List<StatusCount> statuses(long ws, Instant from, Instant to, String readableTeams);

    @Query(
            value = "SELECT q.item_kind AS kind,count(*) AS count FROM review q WHERE q.workspace_id=:ws AND q."
                    + ReviewRepository.REVIEWED_WORK + " AND " + TeamAudience.REVIEW_LISTED_IN_WINDOW
                    + " GROUP BY 1 ORDER BY 2 DESC, 1",
            nativeQuery = true)
    List<WorkKindCount> workKinds(long ws, Instant from, Instant to, String readableTeams);

    interface WorkKindCount {
        String getKind();

        int getCount();
    }

    /**
     * The distinct reviews that the cells of an overview are read from: the observation counts, the feedback counts, and
     * each practice row, which holds both.
     */
    @Query(
            value = """
                    SELECT 'RESULTS' AS cell,CAST(NULL AS bigint) AS practiceId,count(DISTINCT r.review_id) AS reviews FROM result r
                    WHERE r.workspace_id=:ws AND r.recorded_at>=:from AND r.recorded_at<:to AND\s""" + TeamAudience.STAFF_RESULT + """

                    UNION ALL
                    SELECT 'FEEDBACK',NULL,count(DISTINCT f.review_id) FROM feedback f
                    WHERE f.workspace_id=:ws AND f.created_at>=:from AND f.created_at<:to AND\s""" + TeamAudience.FEEDBACK_READABLE + """

                    UNION ALL
                    SELECT 'PRACTICE',parts.practice_id,count(DISTINCT parts.review_id) FROM (
                      SELECT r.practice_id,r.review_id FROM result r
                      WHERE r.workspace_id=:ws AND r.recorded_at>=:from AND r.recorded_at<:to AND\s"""
                    + TeamAudience.STAFF_RESULT + """

                    UNION ALL
                    SELECT r.practice_id,f.review_id FROM feedback f
                    JOIN text_source b ON b.workspace_id=f.workspace_id AND b.feedback_id=f.id
                    JOIN result r ON r.workspace_id=b.workspace_id AND r.id=b.result_id
                    WHERE f.workspace_id=:ws AND f.created_at>=:from AND f.created_at<:to AND\s"""
                    + TeamAudience.FEEDBACK_READABLE + " AND " + TeamAudience.STAFF_RESULT + """

                    ) parts GROUP BY parts.practice_id
                    """,
            nativeQuery = true)
    List<CellReviews> cellReviews(long ws, Instant from, Instant to, String readableTeams, String endedReviews);

    @Query(
            value = """
                    WITH dates AS (
                      SELECT 'REVIEW' AS kind,q.id AS review_id,\s""" + TeamAudience.REVIEW_LISTED_AT + """
                    AS at FROM review q WHERE q.workspace_id=:ws AND q.""" + ReviewRepository.REVIEWED_WORK + " AND "
                    + TeamAudience.REVIEW_LISTED_IN_WINDOW + """

                    UNION ALL SELECT 'RESULT',r.review_id,r.recorded_at FROM result r WHERE r.workspace_id=:ws
                      AND r.recorded_at>=:from AND r.recorded_at<:to AND\s""" + TeamAudience.STAFF_RESULT + """
                    UNION ALL SELECT 'FEEDBACK',f.review_id,f.created_at FROM feedback f WHERE f.workspace_id=:ws
                      AND f.created_at>=:from AND f.created_at<:to AND\s"""
                    + TeamAudience.FEEDBACK_READABLE + """
                    )
                    SELECT width_bucket(CAST(extract(epoch FROM at) AS float8), CAST(:starts AS float8[])) AS bucket,
                      count(DISTINCT review_id) AS cellReviews,
                      count(*) FILTER(WHERE kind='REVIEW') AS reviews,
                      count(*) FILTER(WHERE kind='RESULT') AS results,
                      count(DISTINCT review_id) FILTER(WHERE kind='RESULT') AS resultReviews,
                      count(*) FILTER(WHERE kind='FEEDBACK') AS feedback,
                      count(DISTINCT review_id) FILTER(WHERE kind='FEEDBACK') AS feedbackReviews
                    FROM dates GROUP BY bucket
                    """,
            nativeQuery = true)
    List<BucketCount> buckets(
            long ws, Instant from, Instant to, Long[] starts, String readableTeams, String endedReviews);

    interface OutcomeCount {
        @Nullable
        Long getPracticeId();

        ResultOutcome getOutcome();

        int getCount();

        int getReviews();
    }

    interface FeedbackCount {
        @Nullable
        Long getPracticeId();

        FeedbackState getState();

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
        String getCell();

        @Nullable
        Long getPracticeId();

        int getReviews();
    }

    interface BucketCount {
        int getBucket();

        int getCellReviews();

        int getReviews();

        int getResults();

        int getResultReviews();

        int getFeedback();

        int getFeedbackReviews();
    }
}
