package de.tum.cit.aet.hephaestus.reviews.review;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Query;

public interface PracticeActivityQueries {
    @Query(value = """
        SELECT r.practice_id AS practiceId, date_trunc('week',r.recorded_at,'UTC') AS weekStart,
          count(*) FILTER(WHERE r.outcome='MET') AS met,
          count(*) FILTER(WHERE r.outcome='NOT_MET') AS notMet,
          count(*) FILTER(WHERE r.outcome='DOES_NOT_APPLY') AS doesNotApply,
          count(*) FILTER(WHERE r.outcome='COULD_NOT_DETERMINE') AS couldNotDetermine
        FROM result r
        WHERE r.workspace_id=:ws AND r.recorded_at>=:from AND r.recorded_at<:to AND\s""" + ReviewOverviewRepository.LIVE_RESULT + """
        GROUP BY r.practice_id,weekStart ORDER BY r.practice_id,weekStart
        """, nativeQuery = true)
    List<Week> weeklyResults(long ws, Instant from, Instant to);

    interface Week {
        long getPracticeId();

        Instant getWeekStart();

        int getMet();

        int getNotMet();

        int getDoesNotApply();

        int getCouldNotDetermine();
    }

    /** Sum before joining assignments. A shared review is never divided among its practices. */
    @Query(value = """
        WITH live AS (
          SELECT q.id,extract(epoch FROM q.completed_at-q.created_at) AS seconds
          FROM review q WHERE q.workspace_id=:ws AND q.created_at>=:from AND q.created_at<:to
          AND q.kind IN ('ITEM','SCAN') AND\s""" + BoardAudience.REVIEW_Q + """
        ), prices AS (
          SELECT e.review_id,CASE WHEN bool_and(e.call_state<>'OPEN' AND e.cost_usd IS NOT NULL)
            THEN sum(e.cost_usd) END AS cost
          FROM llm_usage_event e JOIN live ON live.id=e.review_id
          WHERE e.workspace_id=:ws GROUP BY e.review_id
        ), assignments AS (
          SELECT p.practice_id,p.status,live.seconds,prices.cost,count(*) OVER(PARTITION BY p.review_id) AS practices
          FROM live JOIN review_practice p ON p.review_id=live.id AND p.workspace_id=:ws
          LEFT JOIN prices ON prices.review_id=live.id
        )
        SELECT practice_id AS practiceId,practices,count(*) AS total,
          count(*) FILTER(WHERE status='FAILED') AS failed,
          count(*) FILTER(WHERE status='WITHHELD') AS withheld,
          count(seconds) AS timed,
          CAST(round(percentile_cont(0.5) WITHIN GROUP (ORDER BY seconds)) AS bigint) AS medianSeconds,
          CASE WHEN count(cost)=count(*) THEN sum(cost) END AS costUsd
        FROM assignments GROUP BY practice_id,practices ORDER BY practice_id,practices
        """, nativeQuery = true)
    List<Runs> runsByPractice(long ws, Instant from, Instant to);

    interface Runs {
        long getPracticeId();

        int getPractices();

        int getTotal();

        int getFailed();

        int getWithheld();

        int getTimed();

        @Nullable
        Long getMedianSeconds();

        @Nullable
        BigDecimal getCostUsd();
    }

    /** Count the latest answer once, even when a piece cites several results of the practice. */
    @Query(
            value = """
        WITH pieces AS (
          SELECT DISTINCT f.id,r.practice_id FROM feedback f
          JOIN text_source b ON b.workspace_id=f.workspace_id AND b.feedback_id=f.id
          JOIN result r ON r.workspace_id=b.workspace_id AND r.id=b.result_id
          WHERE f.workspace_id=:ws AND f.created_at>=:from AND f.created_at<:to AND\s""" + BoardAudience.FEEDBACK_READABLE + " AND " + ReviewOverviewRepository.LIVE_RESULT + """
        )
        SELECT practice_id AS practiceId,count(a.resolution) AS answered,
          count(*) FILTER(WHERE a.resolution='DISAGREE') AS disagree,
          count(*) FILTER(WHERE a.resolution='NOT_APPLICABLE') AS doesNotFit
        FROM pieces JOIN LATERAL (
          SELECT resolution FROM feedback_response
          WHERE workspace_id=:ws AND feedback_id=pieces.id ORDER BY created_at DESC,id DESC LIMIT 1
        ) a ON true GROUP BY practice_id
        """,
            nativeQuery = true)
    List<Answers> answersByPractice(long ws, Instant from, Instant to);

    interface Answers {
        long getPracticeId();

        int getAnswered();

        int getDisagree();

        int getDoesNotFit();
    }
}
