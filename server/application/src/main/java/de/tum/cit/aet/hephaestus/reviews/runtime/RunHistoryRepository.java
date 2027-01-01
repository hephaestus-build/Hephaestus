package de.tum.cit.aet.hephaestus.reviews.runtime;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
interface RunHistoryRepository extends Repository<ReviewRun, UUID> {
    @Query(value = """
        SELECT u.id,u.runtime_call,cast(u.source_attempt as int),u.started_at,u.dispatched_at,u.ended_at,
            u.runtime_attempt->>'end',u.model,CASE WHEN u.pricing_state<>'UNPRICED' THEN u.cost_usd END,
            cast(u.input_tokens as bigint),cast(u.output_tokens as bigint)
        FROM llm_usage_event u JOIN review_assignment a ON a.workspace_id=u.workspace_id AND a.run_id=u.source_id
            AND a.review_id=u.review_id
        WHERE u.workspace_id=:workspaceId AND a.run_id=:run AND u.runtime_call IN (:calls)
        ORDER BY u.started_at,u.id
        """, nativeQuery = true)
    List<RunAttemptDTO> attempts(long workspaceId, UUID run, List<String> calls);

    @Query(value = """
        SELECT u.id,a.run_id,u.runtime_call,cast(u.source_attempt as int),u.started_at,u.dispatched_at,u.ended_at,
            u.runtime_attempt->>'end',u.model,CASE WHEN u.pricing_state<>'UNPRICED' THEN u.cost_usd END,
            cast(u.input_tokens as bigint),cast(u.cache_read_tokens as bigint),cast(u.output_tokens as bigint),
            step.node,step.detail
        FROM llm_usage_event u JOIN review_assignment a ON a.workspace_id=u.workspace_id
            AND a.review_id=u.review_id AND a.run_id=u.source_id
        LEFT JOIN LATERAL (
          SELECT e.event->'progress'->>'node' AS node,e.event->'progress'->'detail'->>'id' AS detail
          FROM run_event e WHERE e.workspace_id=a.workspace_id AND e.run_id=a.run_id
            AND jsonb_exists(e.event->'progress'->'calls',u.runtime_call)
          ORDER BY e.position DESC LIMIT 1
        ) step ON true
        WHERE u.workspace_id=:workspaceId AND u.review_id=:review AND u.runtime_call IS NOT NULL
            AND (cast(:call as uuid) IS NULL OR u.id=:call)
        ORDER BY u.started_at,u.id
        """, nativeQuery = true)
    List<RunCall> calls(long workspaceId, UUID review, @Nullable UUID call);

    String LAST = """
        FROM review_assignment a LEFT JOIN run_event e ON e.workspace_id=a.workspace_id
            AND e.run_id=a.run_id AND e.position=a.last_position
        """;

    @Query(value = """
        SELECT a.run_id,a.review_id,r.item_id,
            (a.start_ack_at IS NULL OR coalesce(e.event->'progress'->>'state'='waiting',false)),
            coalesce(cast(e.event->'progress'->>'at' as timestamptz),a.start_ack_at,a.queued_at),
            cast(e.event->'progress'->>'until' as timestamptz)
        """ + LAST + """
        JOIN review r ON r.workspace_id=a.workspace_id AND r.id=a.review_id
        WHERE a.workspace_id=:workspaceId AND a.ended_at IS NULL AND a.job_id IS NULL
        """, nativeQuery = true)
    List<RunStatistics.Active> active(long workspaceId);

    @Query(value = """
        SELECT a.review_id,CASE WHEN e.event->>'kind'='historicalRun' THEN e.event->'job'->>'status'
          WHEN a.ended_at IS NOT NULL THEN
          CASE e.event->>'state' WHEN 'failed' THEN 'FAILED' WHEN 'canceled' THEN 'CANCELLED' ELSE 'COMPLETED' END
          WHEN a.start_ack_at IS NULL OR e.event->'progress'->>'state'='waiting' THEN 'QUEUED'
          ELSE 'RUNNING' END,count(*)
        """ + LAST + """
        WHERE a.workspace_id=:workspaceId AND a.review_id=ANY(cast(:reviews as uuid[]))
          AND (a.job_id IS NULL OR e.event->'job'->>'status' IS NOT NULL)
        GROUP BY 1,2
        """, nativeQuery = true)
    List<RunStatistics.Count> counts(long workspaceId, UUID[] reviews);

    @Query("""
        SELECT count(a) FROM ReviewRun a WHERE a.workspaceId=:workspaceId AND a.jobId IS NULL
        AND a.endedAt>=:from AND a.endedAt<=:to
        """)
    long finished(long workspaceId, Instant from, Instant to);

    @Query("""
        SELECT a.runId FROM ReviewRun a WHERE a.workspaceId=:workspaceId AND a.reviewId=:review AND a.endedAt IS NULL
        """)
    Set<UUID> activeOf(long workspaceId, UUID review);

    @Query(value = """
        SELECT a.review_id,a.queued_at,a.start_ack_at,a.ended_at,
            CASE WHEN a.ended_at IS NULL THEN CASE WHEN a.start_ack_at IS NULL THEN a.queued_at
              WHEN e.event->'progress'->>'state'='waiting' THEN greatest(
                cast(e.event->'progress'->>'at' as timestamptz),cast(e.event->'progress'->>'until' as timestamptz)) END END,
            (SELECT cast(sum(greatest(0,extract(epoch from u.ended_at-u.dispatched_at)*1000)) as bigint)
                FROM llm_usage_event u WHERE u.workspace_id=a.workspace_id AND u.review_id=a.review_id
                AND u.source_id=a.run_id AND u.runtime_call IS NOT NULL
                AND u.dispatched_at IS NOT NULL AND u.ended_at IS NOT NULL)
        """ + LAST + """
        WHERE a.workspace_id=:workspaceId AND a.review_id=ANY(cast(:reviews as uuid[])) AND a.job_id IS NULL
        """, nativeQuery = true)
    List<RunStatistics.Timing> times(long workspaceId, UUID[] reviews);

    String VISIBLE = """
        FROM review_assignment a JOIN review r ON r.workspace_id=a.workspace_id AND r.id=a.review_id
        WHERE a.workspace_id=:workspaceId AND r.audience<>'BOARD'
        AND (r.kind<>'TRIAL' OR r.requested_by_id=:account)
        AND (cast(:review as uuid) IS NULL OR r.id=:review)
        """;
    String SESSIONS = """
        FROM llm_usage_event u WHERE u.workspace_id=:workspaceId AND cast(:review as uuid) IS NULL
        AND u.job_type='RUNTIME_SESSION' AND u.source_type='CONVERSATION_TURN'
        AND u.runtime_attempt->>'role' IN ('personal','calibration') AND u.source_id IS NOT NULL
        GROUP BY u.source_id,u.runtime_attempt->>'role'
        """;

    @Query(
            value = "SELECT count(*) FROM (SELECT a.run_id " + VISIBLE + " UNION ALL SELECT u.source_id " + SESSIONS
                    + ") v",
            nativeQuery = true)
    long countVisible(long workspaceId, long account, @Nullable UUID review);

    // Page first. Read only the last event and the totals of the attempts for the selected runs.
    @Query(value = """
        WITH page AS (
          SELECT a.run_id,a.review_id,CASE WHEN r.kind='TRIAL' THEN 'test' ELSE 'review' END AS kind,
            a.queued_at,a.start_ack_at,a.ended_at,a.last_position,a.workflow_version,
            (r.audience='OPERATIONAL' OR a.run_id=ANY(cast(:owned as uuid[]))) AS details, r.status AS review_status,
            NULL::bigint AS attempts, NULL::numeric AS cost
        """ + VISIBLE + """
        UNION ALL
        SELECT u.source_id,NULL::uuid,u.runtime_attempt->>'role',min(u.started_at),min(u.dispatched_at),
          CASE WHEN bool_and(u.call_state<>'OPEN') THEN max(u.ended_at) END,
          NULL::bigint,NULL::jsonb,false,NULL::text,count(*),
          CASE WHEN count(u.cost_usd)=count(*) AND bool_and(u.pricing_state<>'UNPRICED') THEN sum(u.cost_usd) END
        """ + SESSIONS + """
          ORDER BY queued_at DESC,run_id LIMIT :limit OFFSET :offset
        )
        SELECT p.run_id,p.kind,p.review_id,
          CASE WHEN p.details THEN p.workflow_version->>'workflow' END,
          CASE WHEN p.details THEN p.workflow_version->>'id' END,
          CASE WHEN p.ended_at IS NOT NULL THEN
              CASE WHEN e.event->>'kind'='end' THEN e.event->>'state'
                   WHEN p.review_status='CANCELLED' THEN 'canceled'
                   WHEN p.workflow_version->>'blocked' IS NOT NULL THEN 'blocked'
                   ELSE 'ended' END
            WHEN p.start_ack_at IS NULL THEN 'queued'
            WHEN e.event->'progress'->>'state'='waiting' THEN 'waiting' ELSE 'running' END,
          CASE WHEN p.details THEN coalesce(e.event->>'reason',e.event->'progress'->>'why',
            e.event->'progress'->>'reason',p.workflow_version->>'blocked') END,
          p.queued_at,p.start_ack_at,
          coalesce(p.ended_at,CASE WHEN p.details THEN cast(e.event->'progress'->>'at' as timestamptz) END,
            p.start_ack_at,p.queued_at),p.ended_at,CASE WHEN p.details THEN p.last_position END,
          coalesce(p.attempts,bill.attempts),coalesce(p.cost,bill.cost)
        FROM page p LEFT JOIN run_event e ON e.workspace_id=:workspaceId AND e.run_id=p.run_id
          AND e.position=p.last_position AND p.details
        LEFT JOIN LATERAL (
          SELECT count(*) AS attempts,
            CASE WHEN count(u.cost_usd)=count(*) AND bool_and(u.pricing_state<>'UNPRICED') THEN sum(u.cost_usd) END AS cost
          FROM llm_usage_event u WHERE u.workspace_id=:workspaceId AND u.review_id=p.review_id
            AND u.source_id=p.run_id AND u.runtime_call IS NOT NULL
        ) bill ON p.details
        ORDER BY p.queued_at DESC,p.run_id
        """, nativeQuery = true)
    List<RunSummaryDTO> page(
            long workspaceId, long account, @Nullable UUID review, int limit, long offset, UUID[] owned);

    @Query(value = """
        SELECT t.id,t.run_id,t.practice_id,t.practice_version_id,
            coalesce(t.closure->>'kind',CASE WHEN r.id IS NOT NULL THEN 'check' ELSE 'open' END),
            t.reason,t.check_id,coalesce(r.outcome,t.closure->'judgment'->>'outcome')
        FROM review_target t LEFT JOIN review_check r ON r.workspace_id=t.workspace_id AND r.review_id=t.review_id AND r.id=t.check_id
        WHERE t.workspace_id=:workspaceId AND t.review_id=:review
          AND (cast(:person as bigint) IS NULL OR t.person_account_id=:person)
          AND (t.closed_at IS NULL OR t.closure IS NOT NULL OR r.id IS NOT NULL)
        ORDER BY t.practice_id,t.id
        """, nativeQuery = true)
    List<Outcome> outcomes(long workspaceId, UUID review, @Nullable Long person);

    /** What one check of a review closed with. Practices owns the name of its practice version. */
    record Outcome(
            UUID target,
            UUID run,
            long practiceId,
            long practiceVersionId,
            String state,
            @Nullable String reason,
            @Nullable UUID checkId,
            @Nullable String verdict) {
        RunOutcomeDTO named(@Nullable String practiceName) {
            return new RunOutcomeDTO(
                    target, run, practiceId, practiceVersionId, state, reason, checkId, verdict, practiceName);
        }
    }

    @Query("""
        SELECT e FROM RunEvent e WHERE e.workspaceId=:workspaceId AND e.runId=:run AND e.position>:after
        ORDER BY e.position LIMIT :size
        """)
    List<RunEvent> events(long workspaceId, UUID run, long after, int size);

    /** What a target closed with. The quotes of a check are its own rows, so only a target without one gives them here. */
    record Closure(@Nullable UUID checkId, String content) {}

    @Query(value = """
        SELECT t.check_id,cast(jsonb_build_object('coverage',t.closure->'coverage','missing',t.closure->'missing',
          'evidence',CASE WHEN t.check_id IS NULL THEN coalesce(t.closure->'evidence',t.closure->'judgment'->'evidence') END) as text)
        FROM review_target t WHERE t.workspace_id=:workspaceId AND t.run_id=:run AND t.id=:target AND t.closure IS NOT NULL
        """, nativeQuery = true)
    Optional<Closure> closure(long workspaceId, UUID run, UUID target);
}
