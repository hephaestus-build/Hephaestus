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

/** Review counts and the results that staff can read. */
public interface ReviewOverviewRepository extends Repository<Review, UUID> {
    String REVIEWS = "((:liveOnly = true AND q." + ReviewRepository.REVIEWED_WORK + ") OR (:liveOnly = false AND "
            + ReviewRepository.IN_REVIEW_HISTORY + "))";

    /** The first review's time, a hidden review's as its UTC day, as the lists sort it (ADR 0125 decision 14). */
    @Query(
            value = "SELECT min(" + BoardAudience.REVIEW_LISTED_AT + ") FROM review q WHERE q.workspace_id=:ws"
                    + " AND " + REVIEWS,
            nativeQuery = true)
    Optional<Instant> first(long ws, boolean liveOnly);

    @Query(value = """
        SELECT r.practice_id AS practiceId, r.outcome, count(*) AS count
        FROM result r
        WHERE r.workspace_id=:ws AND r.recorded_at>=:from AND r.recorded_at<:to AND\s""" + BoardAudience.STAFF_RESULT + """

        GROUP BY GROUPING SETS ((r.practice_id,r.outcome),(r.outcome))
        """, nativeQuery = true)
    List<OutcomeCount> outcomes(long ws, Instant from, Instant to);

    @Query(value = """
          WITH observations AS (
            SELECT r.practice_id,
              EXISTS (SELECT 1 FROM result_mark m WHERE m.workspace_id=r.workspace_id AND m.result_id=r.id
                      AND m.kind='INCORRECT' AND m.removed_at IS NULL) AS marked
            FROM result r
            WHERE r.workspace_id=:ws AND r.recorded_at>=:from AND r.recorded_at<:to AND\s""" + BoardAudience.STAFF_RESULT + """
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
                    + REVIEWS + " AND " + BoardAudience.REVIEW_LISTED_IN_WINDOW
                    + " GROUP BY 1",
            nativeQuery = true)
    List<StatusCount> statuses(long ws, boolean liveOnly, Instant from, Instant to);

    @Query(
            value = "SELECT q.item_kind AS kind,count(*) AS count FROM review q WHERE q.workspace_id=:ws AND "
                    + REVIEWS + " AND " + BoardAudience.REVIEW_LISTED_IN_WINDOW
                    + " GROUP BY 1 ORDER BY 2 DESC, 1",
            nativeQuery = true)
    List<WorkKindCount> workKinds(long ws, boolean liveOnly, Instant from, Instant to);

    @Query(value = """
        SELECT coalesce(q.stop_reason,'UNKNOWN') AS reason, count(*) AS amount
        FROM review q WHERE q.workspace_id=:ws AND q.status='FAILED' AND\s""" + REVIEWS + " AND " + BoardAudience.REVIEW_LISTED_IN_WINDOW + """

        GROUP BY 1
        """, nativeQuery = true)
    List<StopCount> stops(long ws, boolean liveOnly, Instant from, Instant to);

    interface StopCount {
        String getReason();

        int getAmount();
    }

    interface WorkKindCount {
        String getKind();

        int getCount();
    }

    @Query(value = """
        SELECT r.practice_id AS practiceId,count(DISTINCT r.review_id) AS reviews FROM result r
        WHERE r.workspace_id=:ws AND r.recorded_at>=:from AND r.recorded_at<:to AND\s""" + BoardAudience.STAFF_RESULT + " GROUP BY r.practice_id", nativeQuery = true)
    List<CellReviews> cellReviews(long ws, Instant from, Instant to);

    @Query(
            value = """
                    WITH dates AS (
                      SELECT 'REVIEW' AS kind,\s""" + BoardAudience.REVIEW_LISTED_AT + """

                    AS at, q.status AS state, q.item_kind AS work_kind, NULL::bigint AS practice_id FROM review q WHERE q.workspace_id=:ws AND\s""" + REVIEWS + " AND "
                    + BoardAudience.REVIEW_LISTED_IN_WINDOW + """

                    UNION ALL SELECT 'RESULT',r.recorded_at,r.outcome,NULL,r.practice_id FROM result r WHERE r.workspace_id=:ws
                      AND r.recorded_at>=:from AND r.recorded_at<:to AND\s""" + BoardAudience.STAFF_RESULT + """
                    )
                    SELECT width_bucket(CAST(extract(epoch FROM at) AS float8), CAST(:starts AS float8[])) AS bucket,
                      kind,state,work_kind AS "workKind",practice_id AS "practiceId",count(*) AS amount
                    FROM dates GROUP BY 1,2,3,4,5
                    """,
            nativeQuery = true)
    List<BucketCount> buckets(long ws, boolean liveOnly, Instant from, Instant to, Long[] starts);

    interface OutcomeCount {
        @Nullable
        Long getPracticeId();

        ResultOutcome getOutcome();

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
        long getPracticeId();

        int getReviews();
    }

    interface BucketCount {
        int getBucket();

        String getKind();

        String getState();

        @Nullable
        String getWorkKind();

        @Nullable
        Long getPracticeId();

        int getAmount();
    }
}
