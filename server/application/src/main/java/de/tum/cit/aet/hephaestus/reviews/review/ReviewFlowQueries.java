package de.tum.cit.aet.hephaestus.reviews.review;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.Query;

/** The clock for the live flow excludes tests and reviews whose exact times are private. */
public interface ReviewFlowQueries {
    @Query(value = """
        WITH visible AS (
          SELECT q.created_at,q.completed_at,q.status,q.stop_reason FROM review q
          WHERE q.workspace_id=:ws AND q.kind IN ('ITEM','SCAN')
            AND (q.created_at>:start OR q.completed_at>:start OR q.status IN ('QUEUED','RUNNING'))
            AND NOT \s""" + BoardAudience.REVIEW_HIDDEN + """
        ), events AS (
          SELECT e.at_time,e.event_type,q.stop_reason FROM visible q
          CROSS JOIN LATERAL (VALUES (q.created_at,'REQUEST'),(q.completed_at,q.status)) e(at_time,event_type)
          WHERE e.at_time>:start AND e.at_time<=:now
        )
        SELECT h.i AS slot, count(*) FILTER(WHERE event_type='REQUEST') AS arrived,
         count(*) FILTER(WHERE event_type IN ('COMPLETE','PARTIAL')) AS finished,
         count(*) FILTER(WHERE event_type='FAILED') AS failed,
         count(*) FILTER(WHERE event_type='CANCELLED') AS removed,
         count(*) FILTER(WHERE event_type<>'REQUEST' AND stop_reason IN ('TIMED_OUT','DEADLINE')) AS timeouts,
         count(*) FILTER(WHERE event_type='FAILED' AND stop_reason IN ('TIMED_OUT','DEADLINE')) AS failedTimeouts,
         (SELECT count(*) FROM visible WHERE status IN ('QUEUED','RUNNING')) AS pending
        FROM generate_series(0,5) h(i)
        LEFT JOIN events ON ceil(extract(epoch FROM (at_time-CAST(:start AS timestamptz)))/3600)-1=h.i
        GROUP BY h.i ORDER BY h.i
        """, nativeQuery = true)
    List<Hour> traffic(long ws, Instant start, Instant now);

    /** The same finishes and open start of the interval as the hourly chart. */
    @Query(value = """
        SELECT EXISTS (SELECT 1 FROM review q
          WHERE q.workspace_id=:ws AND q.kind IN ('ITEM','SCAN')
            AND q.status IN ('COMPLETE','PARTIAL') AND q.completed_at>:start AND q.completed_at<=:now
            AND \s""" + BoardAudience.REVIEW_Q + ")", nativeQuery = true)
    boolean finishedInWindow(long ws, Instant start, Instant now);

    interface Hour {
        long getArrived();

        long getFinished();

        long getFailed();

        long getRemoved();

        long getTimeouts();

        long getFailedTimeouts();

        long getPending();
    }

    @Query(value = """
        SELECT CASE WHEN reason IN ('MODEL_UNAVAILABLE','REVIEW_MODEL_UNBOUND') THEN 'MODEL'
                    WHEN reason='BUDGET_EXHAUSTED' THEN 'BUDGET' ELSE 'PAUSED' END AS cause,
               count(*) AS amount,min(occurred_at) AS oldest,
               CASE WHEN occurred_at<=:start THEN -1
                    ELSE CAST(ceil(extract(epoch FROM (occurred_at-CAST(:start AS timestamptz)))/3600)-1 AS int) END AS slot
        FROM review_occasion WHERE workspace_id=:ws AND event_id IS NOT NULL AND state='WAITING'
          AND reason IN ('MODEL_UNAVAILABLE','REVIEW_MODEL_UNBOUND','BUDGET_EXHAUSTED','PRACTICES_DISABLED','WORKSPACE_INACTIVE')
        GROUP BY 1,4
        """, nativeQuery = true)
    List<Hold> changeHolds(long ws, Instant start);

    interface Hold {
        String getCause();

        long getAmount();

        Instant getOldest();

        int getSlot();
    }

    @Query(value = """
        SELECT j.id AS job,q.id AS review,q.item_id AS item,a.lease_epoch AS attempt,
               CASE WHEN a.kind='REVIEW_COMPOSE' THEN 'FEEDBACK'
                    WHEN j.execution_started_at IS NULL THEN 'PREPARING' ELSE 'REVIEW' END AS stage,
               CASE WHEN a.kind='REVIEW_COMPOSE' THEN j.started_at
                    ELSE coalesce(j.execution_started_at,j.started_at) END AS since
        FROM review_job j JOIN review q ON q.workspace_id=j.workspace_id AND q.id=j.review_id
        JOIN agent_run a ON j.workspace_id=a.workspace_id AND j.run_id=a.id
        WHERE j.workspace_id=:ws AND j.status='RUNNING' AND j.started_at IS NOT NULL AND q.kind IN ('ITEM','SCAN')
          AND j.review_id=ANY(CAST(:ids AS uuid[]))
        ORDER BY since,j.id
        """, nativeQuery = true)
    List<Running> activeSteps(long ws, UUID[] ids);

    interface Running {
        UUID getJob();

        UUID getReview();

        long getItem();

        int getAttempt();

        String getStage();

        Instant getSince();
    }

    @Query(value = """
        SELECT span.step AS stage, percentile_cont(0.5) WITHIN GROUP(ORDER BY span.seconds) AS typical,
            percentile_cont(0.9) WITHIN GROUP(ORDER BY span.seconds) AS slow
        FROM review q JOIN review_job j ON j.workspace_id=q.workspace_id AND j.review_id=q.id
        JOIN agent_run a ON j.workspace_id=a.workspace_id AND j.run_id=a.id
        CROSS JOIN LATERAL (VALUES
           ('WAITING',extract(epoch FROM j.started_at-a.available_at)),
           ('PREPARING',CASE WHEN a.kind='REVIEW' THEN extract(epoch FROM j.execution_started_at-j.started_at) END),
           ('REVIEW',CASE WHEN a.kind='REVIEW' THEN extract(epoch FROM j.completed_at-j.execution_started_at) END),
           ('FEEDBACK',CASE WHEN a.kind='REVIEW_COMPOSE' THEN extract(epoch FROM j.completed_at-j.started_at) END)
        ) span(step,seconds)
        WHERE q.workspace_id=:ws AND q.kind IN ('ITEM','SCAN') AND j.status='COMPLETED'
          AND j.completed_at>:start AND j.completed_at<=:now AND a.lease_epoch=1 AND span.seconds>=0
          AND NOT \s""" + BoardAudience.REVIEW_HIDDEN + " GROUP BY span.step HAVING count(*)>=10", nativeQuery = true)
    List<Range> stageRanges(long ws, Instant start, Instant now);

    interface Range {
        String getStage();

        double getTypical();

        double getSlow();
    }
}
