package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

interface WorkspaceActivityRepository extends Repository<Review, UUID> {
    @Query(value = """
        SELECT EXISTS (SELECT 1 FROM agent_run a WHERE a.workspace_id=:ws
          AND a.kind IN ('REVIEW','REVIEW_COMPOSE','TURN','ANSWER','FEEDBACK'))
          OR EXISTS (SELECT 1 FROM review q WHERE q.workspace_id=:ws AND q.kind='TRIAL')
        """, nativeQuery = true)
    boolean hasOverviewRuns(long ws);

    /** Count the tests themselves, including tests without a job, not the attempts that run them. A trial selects one practice. */
    @Query(value = """
        WITH trials AS (
          SELECT id,workspace_id,created_at,status,saved_case_id,checks->>'comparisonId' AS comparison,
                 count(*) OVER (PARTITION BY checks->>'comparisonId') AS tests
            FROM review WHERE workspace_id=:ws AND kind='TRIAL' AND created_at>=:start AND created_at<:end
        )
        SELECT count(DISTINCT rp.practice_id) AS practices, count(DISTINCT rp.practice_version_id) AS versions,
               date_trunc(:unit,q.created_at,'UTC') AS day, count(*) AS amount,
               count(DISTINCT q.saved_case_id) AS "savedCases",
               count(DISTINCT q.comparison) FILTER (WHERE q.tests>1) AS comparisons,
               count(*) FILTER (WHERE q.status='QUEUED') AS queued,
               count(*) FILTER (WHERE q.status='RUNNING') AS running,
               count(*) FILTER (WHERE q.status='COMPLETE') AS complete,
               count(*) FILTER (WHERE q.status='PARTIAL') AS partial,
               count(*) FILTER (WHERE q.status='FAILED') AS failed,
               count(*) FILTER (WHERE q.status='CANCELLED') AS cancelled
          FROM trials q
          LEFT JOIN review_practice rp ON rp.workspace_id=q.workspace_id AND rp.review_id=q.id
         GROUP BY GROUPING SETS ((), (3))
         ORDER BY day
        """, nativeQuery = true)
    List<PracticeTests> practiceTests(long ws, Instant start, Instant end, String unit);

    interface PracticeTests {
        @Nullable
        Instant getDay();

        long getAmount();

        long getPractices();

        long getVersions();

        long getSavedCases();

        long getComparisons();

        long getQueued();

        long getRunning();

        long getComplete();

        long getPartial();

        long getFailed();

        long getCancelled();
    }

    /** One row per UTC interval, operation and outcome. Time between claims is not measured separately. */
    @Query(value = """
        SELECT date_trunc(CASE WHEN q.audience='BOARD' THEN 'day' ELSE :unit END,a.created_at,'UTC') AS day,
          CASE WHEN q.kind='TRIAL' THEN 'CALIBRATION'
               WHEN a.kind IN ('TURN','ANSWER') THEN 'TURN'
               WHEN a.kind='FEEDBACK' THEN 'FEEDBACK'
               WHEN a.kind='REVIEW_COMPOSE' THEN 'REVIEW'
               WHEN q.kind IS NOT NULL THEN 'REVIEW' ELSE 'OTHER' END AS operation,
          a.stop_reason AS outcome, a.state, COUNT(*) AS amount,
          COUNT(*) FILTER (WHERE a.lease_epoch>1) AS retried,
          SUM(EXTRACT(EPOCH FROM a.started_at-a.created_at)) FILTER (WHERE q.audience IS DISTINCT FROM 'BOARD') AS waiting,
          SUM(EXTRACT(EPOCH FROM a.ended_at-a.started_at)) FILTER (WHERE q.audience IS DISTINCT FROM 'BOARD') AS elapsed,
          SUM(EXTRACT(EPOCH FROM a.ended_at-a.created_at)) FILTER (WHERE a.stop_reason='COMPLETED' AND q.audience IS DISTINCT FROM 'BOARD') AS "completionSeconds"
        FROM agent_run a
        LEFT JOIN review_job j ON j.workspace_id=a.workspace_id AND (j.run_id=a.id OR j.handed_off_run_id=a.id)
        LEFT JOIN review q ON q.workspace_id=a.workspace_id AND q.id=coalesce(j.review_id,
            CASE WHEN a.kind='REVIEW' THEN (SELECT e.review_id FROM llm_usage_event e
                WHERE e.workspace_id=a.workspace_id AND e.run_id=a.id AND e.review_id IS NOT NULL LIMIT 1) END)
        WHERE a.workspace_id=:ws AND a.kind IN ('REVIEW','REVIEW_COMPOSE','TURN','ANSWER','FEEDBACK')
          AND a.created_at>=:start AND a.created_at<:end
        GROUP BY 1,2,3,4 ORDER BY 1,2,3,4
        """, nativeQuery = true)
    List<RunDay> runDays(long ws, Instant start, Instant end, String unit);

    interface RunDay {
        Instant getDay();

        String getOperation();

        @Nullable
        String getOutcome();

        String getState();

        long getAmount();

        long getRetried();

        @Nullable
        Double getWaiting();

        @Nullable
        Double getElapsed();

        @Nullable
        Double getCompletionSeconds();
    }

    @WorkspaceAgnostic("Reads the database clock")
    @Query(value = "SELECT clock_timestamp()", nativeQuery = true)
    Instant databaseClock();
}
