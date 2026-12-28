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

/** Stored results for live work. Calibration cannot contribute to a workspace outcome. */
public interface ReviewOverviewRepository extends Repository<Review, UUID> {
    String LIVE_RESULT =
            "EXISTS (SELECT 1 FROM review live WHERE live.id=r.review_id AND live.workspace_id=r.workspace_id AND live.kind IN ('ITEM','SCAN'))";
    /** The first review's time, a hidden review's as its UTC day, as the lists sort it (ADR 0125 decision 14). */
    @Query(
            value = "SELECT min(" + TeamAudience.REVIEW_LISTED_AT + ") FROM review q WHERE q.workspace_id=:ws" + " AND "
                    + ReviewRepository.IN_REVIEW_HISTORY,
            nativeQuery = true)
    Optional<Instant> first(long ws, @Nullable Long reader, String readableTeams);

    @Query(value = """
        SELECT r.practice_id AS practiceId, r.outcome, count(*) AS count
        FROM result r
        WHERE r.workspace_id=:ws AND r.recorded_at>=:from AND r.recorded_at<:to AND\s""" + LIVE_RESULT + """

        GROUP BY GROUPING SETS ((r.practice_id,r.outcome),(r.outcome))
        """, nativeQuery = true)
    List<OutcomeCount> outcomes(long ws, Instant from, Instant to);

    @Query(
            value = """
                WITH pieces AS (SELECT DISTINCT f.id,f.state,r.practice_id FROM feedback f
                  JOIN text_source b ON b.workspace_id=f.workspace_id AND b.feedback_id=f.id
                  JOIN result r ON r.workspace_id=b.workspace_id AND r.id=b.result_id
                  WHERE f.workspace_id=:ws AND f.created_at>=:from AND f.created_at<:to AND\s""" + TeamAudience.FEEDBACK_READABLE + " AND " + LIVE_RESULT + """
                )
                SELECT practice_id AS practiceId,state,count(*) AS count
                FROM pieces GROUP BY practice_id,state
                UNION ALL
                SELECT NULL AS practiceId,f.state,count(*) AS count FROM feedback f
                WHERE f.workspace_id=:ws AND f.created_at>=:from AND f.created_at<:to AND\s"""
                    + TeamAudience.FEEDBACK_READABLE + """

                GROUP BY f.state
                """,
            nativeQuery = true)
    List<FeedbackCount> feedback(long ws, Instant from, Instant to, String readableTeams, String endedReviews);

    @Query(value = """
          WITH observations AS (
            SELECT r.practice_id,
              EXISTS (SELECT 1 FROM result_mark m WHERE m.workspace_id=r.workspace_id AND m.result_id=r.id
                      AND m.kind='INCORRECT' AND m.removed_at IS NULL) AS marked
            FROM result r
            WHERE r.workspace_id=:ws AND r.recorded_at>=:from AND r.recorded_at<:to AND\s""" + LIVE_RESULT + """
          )
          SELECT practice_id AS practiceId,count(*) FILTER(WHERE marked) AS count
          FROM observations
          GROUP BY GROUPING SETS ((practice_id),())
          HAVING bool_or(marked) OR GROUPING(practice_id)=1
          """, nativeQuery = true)
    List<MarkedCount> incorrect(long ws, Instant from, Instant to);

    /** A hidden review counts in the window of its UTC day, as the review list filters it (ADR 0125 decision 14). */
    @Query(
            value = "SELECT q.status AS status,count(*) AS count FROM review q WHERE q.workspace_id=:ws AND "
                    + ReviewRepository.IN_REVIEW_HISTORY + " AND " + TeamAudience.REVIEW_LISTED_IN_WINDOW
                    + " GROUP BY 1",
            nativeQuery = true)
    List<StatusCount> statuses(long ws, @Nullable Long reader, Instant from, Instant to, String readableTeams);

    @Query(
            value = "SELECT q.item_kind AS kind,count(*) AS count FROM review q WHERE q.workspace_id=:ws AND "
                    + ReviewRepository.IN_REVIEW_HISTORY + " AND " + TeamAudience.REVIEW_LISTED_IN_WINDOW
                    + " GROUP BY 1 ORDER BY 2 DESC, 1",
            nativeQuery = true)
    List<WorkKindCount> workKinds(long ws, @Nullable Long reader, Instant from, Instant to, String readableTeams);

    /** Use the same time and workspace predicates as the tiles. The row counts are additive. */
    @Query(
            value = """
        SELECT 'REVIEWS' AS stage, coalesce(q.stop_reason,'UNKNOWN') AS reason, count(*) AS amount
        FROM review q WHERE q.workspace_id=:ws AND q.status='FAILED' AND\s""" + ReviewRepository.IN_REVIEW_HISTORY + " AND " + TeamAudience.REVIEW_LISTED_IN_WINDOW + """

        GROUP BY 1,2
        UNION ALL
        SELECT CASE WHEN f.state='FAILED' THEN 'DELIVERY' ELSE 'WITHHELD' END AS stage,
               coalesce(f.stop_reason,CASE WHEN f.state='REJECTED' THEN 'REJECTED' ELSE 'UNKNOWN' END) AS reason,
               count(*) AS amount
        FROM feedback f WHERE f.workspace_id=:ws AND f.created_at>=:from AND f.created_at<:to
          AND f.state IN ('WITHHELD','REJECTED','FAILED') AND\s"""
                    + TeamAudience.FEEDBACK_READABLE + """

        GROUP BY 1,2 ORDER BY 1,3 DESC,2
        """,
            nativeQuery = true)
    List<StopCount> stops(
            long ws, @Nullable Long reader, Instant from, Instant to, String readableTeams, String endedReviews);

    interface StopCount {
        String getStage();

        String getReason();

        int getAmount();
    }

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
                    SELECT 'PRACTICE' AS cell,r.practice_id AS practiceId,count(DISTINCT r.review_id) AS reviews FROM result r
                    WHERE r.workspace_id=:ws AND r.recorded_at>=:from AND r.recorded_at<:to AND\s"""
                    + LIVE_RESULT + " GROUP BY r.practice_id" + """

                    UNION ALL
                    SELECT 'PRACTICE_FEEDBACK',r.practice_id,count(DISTINCT f.review_id) FROM feedback f
                    JOIN text_source b ON b.workspace_id=f.workspace_id AND b.feedback_id=f.id
                    JOIN result r ON r.workspace_id=b.workspace_id AND r.id=b.result_id
                    WHERE f.workspace_id=:ws AND f.created_at>=:from AND f.created_at<:to AND\s"""
                    + TeamAudience.FEEDBACK_READABLE + " AND " + LIVE_RESULT + """

                    GROUP BY r.practice_id
                    """,
            nativeQuery = true)
    List<CellReviews> cellReviews(long ws, Instant from, Instant to, String readableTeams, String endedReviews);

    @Query(
            value = """
                    WITH dates AS (
                      SELECT 'REVIEW' AS kind,\s""" + TeamAudience.REVIEW_LISTED_AT + """

                    AS at FROM review q WHERE q.workspace_id=:ws AND\s""" + ReviewRepository.IN_REVIEW_HISTORY + " AND "
                    + TeamAudience.REVIEW_LISTED_IN_WINDOW + """

                    UNION ALL SELECT 'RESULT',r.recorded_at FROM result r WHERE r.workspace_id=:ws
                      AND r.recorded_at>=:from AND r.recorded_at<:to AND\s""" + LIVE_RESULT + """
                    UNION ALL SELECT 'FEEDBACK',f.created_at FROM feedback f WHERE f.workspace_id=:ws
                      AND f.created_at>=:from AND f.created_at<:to AND\s"""
                    + TeamAudience.FEEDBACK_READABLE + """
                    )
                    SELECT width_bucket(CAST(extract(epoch FROM at) AS float8), CAST(:starts AS float8[])) AS bucket,
                      count(*) FILTER(WHERE kind='REVIEW') AS reviews,
                      count(*) FILTER(WHERE kind='RESULT') AS results,
                      count(*) FILTER(WHERE kind='FEEDBACK') AS feedback
                    FROM dates GROUP BY bucket
                    """,
            nativeQuery = true)
    List<BucketCount> buckets(
            long ws,
            @Nullable Long reader,
            Instant from,
            Instant to,
            Long[] starts,
            String readableTeams,
            String endedReviews);

    interface OutcomeCount {
        @Nullable
        Long getPracticeId();

        ResultOutcome getOutcome();

        int getCount();
    }

    interface FeedbackCount {
        @Nullable
        Long getPracticeId();

        FeedbackState getState();

        int getCount();
    }

    interface MarkedCount {
        @Nullable
        Long getPracticeId();

        int getCount();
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

        int getReviews();

        int getResults();

        int getFeedback();
    }
}
