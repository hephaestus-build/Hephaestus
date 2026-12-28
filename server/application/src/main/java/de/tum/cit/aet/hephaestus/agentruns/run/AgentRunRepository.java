package de.tum.cit.aet.hephaestus.agentruns.run;

import static de.tum.cit.aet.hephaestus.agentruns.run.AgentRunOrder.DUE_SINCE;
import static de.tum.cit.aet.hephaestus.agentruns.run.AgentRunOrder.EFFECTIVE_BAND;
import static de.tum.cit.aet.hephaestus.agentruns.run.AgentRunOrder.EVENT_FRESHNESS;
import static de.tum.cit.aet.hephaestus.agentruns.run.AgentRunOrder.REVIEW_SOURCE;

import de.tum.cit.aet.hephaestus.accounts.authority.AuthorizationStamp;
import de.tum.cit.aet.hephaestus.platform.evaluation.EvaluationWork;
import de.tum.cit.aet.hephaestus.platform.persistence.MaintenanceBarrier;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Every write of a run is a conditional update on the database clock. A write of a holder names its epoch and changes
 * nothing under another one. {@code clock_timestamp()} rather than {@code now()}: a lease is compared with the time of
 * the statement, not with the start of a transaction that may have waited for a lock. Conversation work deadlines can use scenario time during an evaluation.
 */
interface AgentRunRepository extends JpaRepository<AgentRun, UUID> {

    @Query(value = """
        SELECT EXISTS (SELECT 1 FROM agent_run a WHERE a.workspace_id=:ws
          AND a.kind IN ('REVIEW','REVIEW_COMPOSE','TURN','ANSWER','FEEDBACK'))
          OR EXISTS (SELECT 1 FROM review q WHERE q.workspace_id=:ws AND q.kind='TRIAL')
        """, nativeQuery = true)
    boolean hasOverviewRuns(long ws);

    @Query(value = """
        SELECT COUNT(DISTINCT t.account_id)
          FROM agent_run a JOIN conversation_turn t ON t.workspace_id=a.workspace_id AND t.run_id=a.id
         WHERE a.workspace_id=:ws AND a.kind IN ('TURN','ANSWER')
           AND a.created_at>=:start AND a.created_at<:end
        """, nativeQuery = true)
    long knownParticipants(long ws, Instant start, Instant end);

    String MENTORING_METADATA = """
        LEFT JOIN conversation_turn t ON t.workspace_id=a.workspace_id AND t.run_id=a.id
        LEFT JOIN account person ON person.id=t.account_id AND person.deleted_at IS NULL
        LEFT JOIN LATERAL (
          SELECT string_agg(DISTINCT e.model, ', ' ORDER BY e.model) AS models,
                 SUM(e.input_tokens+e.cache_read_tokens+e.cache_write_tokens+e.output_tokens) FILTER (WHERE e.call_state='ENDED') AS tokens,
                 CASE WHEN bool_or(e.pricing_state='UNPRICED') FILTER (WHERE e.call_state='ENDED')
                      THEN NULL ELSE SUM(e.cost_usd) FILTER (WHERE e.call_state='ENDED') END AS cost
          FROM llm_usage_event e WHERE e.workspace_id=a.workspace_id AND e.run_id=a.id
        ) usage ON true
        """;

    // Match runDays, including composition after reviews and excluding practice tests.
    String MENTORING_RUNS = """
        WITH activity AS (
          SELECT a.id, a.workspace_id, a.created_at,
                 CASE WHEN q.audience IS DISTINCT FROM 'BOARD' THEN a.started_at END AS started_at,
                 CASE WHEN q.audience IS DISTINCT FROM 'BOARD' THEN a.ended_at END AS ended_at,
                 CASE WHEN a.kind IN ('REVIEW_COMPOSE','FEEDBACK') AND q.audience='OPERATIONAL' THEN q.id END AS review_id,
                 CASE WHEN a.kind IN ('TURN','ANSWER') THEN 'MESSAGE' ELSE 'REVIEW' END AS source,
                 CASE WHEN a.state='LEASED' THEN 'RUNNING' ELSE COALESCE(a.stop_reason,a.state) END AS status
          FROM agent_run a
          LEFT JOIN review_job j ON j.workspace_id=a.workspace_id AND (j.run_id=a.id OR j.handed_off_run_id=a.id)
          LEFT JOIN review q ON q.workspace_id=a.workspace_id AND q.id=j.review_id
          WHERE a.workspace_id=:ws AND a.kind IN ('TURN','ANSWER','REVIEW_COMPOSE','FEEDBACK')
            AND a.created_at>=:start AND a.created_at<:end AND q.kind IS DISTINCT FROM 'TRIAL'
        ), selected AS (
          SELECT * FROM activity WHERE (:source='ALL' OR source=:source) AND (:status='ALL' OR status=:status)
        )
        """;

    @Query(
            value = MENTORING_RUNS + """
        SELECT a.id, a.review_id AS "reviewId", a.source, a.status, a.created_at AS "createdAt", a.started_at AS "startedAt",
               a.ended_at AS "endedAt",
               COALESCE(person.display_name, (
                 SELECT string_agg(subject.display_name, ', ' ORDER BY subject.display_name, subject.id)
                 FROM account subject WHERE subject.deleted_at IS NULL AND subject.id IN (
                   SELECT CAST(i.detail->>'developerId' AS bigint) FROM review_item i
                   WHERE i.workspace_id=a.workspace_id AND i.review_id=a.review_id AND i.state<>'WITHHELD'
                 )
               )) AS participant, usage.models, usage.cost
        FROM selected a
        """ + MENTORING_METADATA + """
        ORDER BY a.created_at DESC, a.id DESC
        """,
            countQuery = MENTORING_RUNS + " SELECT count(*) FROM selected",
            nativeQuery = true)
    Page<MentoringRow> mentoringRuns(
            long ws, Instant start, Instant end, String source, String status, Pageable pageable);

    interface MentoringRow {
        @Nullable
        UUID getReviewId();

        UUID getId();

        String getSource();

        String getStatus();

        Instant getCreatedAt();

        @Nullable
        Instant getStartedAt();

        @Nullable
        Instant getEndedAt();

        @Nullable
        String getParticipant();

        @Nullable
        String getModels();

        @Nullable
        BigDecimal getCost();
    }

    /** Only the participant and operational data. No message, conversation key or tool input. */
    @Query(value = """
        SELECT a.kind AS operation, a.state, a.hold_reason AS hold,
               CASE WHEN a.state='LEASED' THEN COALESCE(a.started_at,a.created_at) ELSE a.created_at END AS since,
               CASE WHEN a.state='LEASED' THEN a.lease_epoch ELSE a.lease_epoch+1 END AS attempt,
               usage.models, usage.tokens, usage.cost, person.display_name AS participant
        FROM agent_run a
        """ + MENTORING_METADATA + """
        WHERE a.workspace_id=:ws AND a.kind IN ('TURN','ANSWER','FEEDBACK') AND a.state IN ('QUEUED','LEASED')
        ORDER BY a.created_at,a.id
        """, nativeQuery = true)
    List<ActiveMentoring> activeMentoring(long ws);

    interface ActiveMentoring {
        String getOperation();

        String getState();

        Instant getSince();

        @Nullable
        String getHold();

        int getAttempt();

        @Nullable
        String getModels();

        @Nullable
        Long getTokens();

        @Nullable
        String getParticipant();

        @Nullable
        BigDecimal getCost();
    }

    /** Count the tests themselves, including tests without a job, not the attempts that run them. A trial selects one practice. */
    @Query(value = """
        WITH trials AS (
          SELECT id,workspace_id,created_at,status,saved_case_id,checks->>'comparisonId' AS comparison,
                 count(*) OVER (PARTITION BY checks->>'comparisonId') AS tests
            FROM review WHERE workspace_id=:ws AND kind='TRIAL' AND created_at>=:start AND created_at<:end
        )
        SELECT count(DISTINCT rp.practice_id) AS practices, count(DISTINCT rp.practice_version_id) AS versions,
               date_trunc('day',q.created_at,'UTC') AS day, count(*) AS amount,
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
         GROUP BY GROUPING SETS ((), (date_trunc('day',q.created_at,'UTC')))
         ORDER BY day
        """, nativeQuery = true)
    List<PracticeTests> practiceTests(long ws, Instant start, Instant end);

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

    /** One row per UTC day, operation and outcome. Time between claims is not measured separately. */
    @Query(value = """
        SELECT date_trunc('day',a.created_at,'UTC') AS day,
          CASE WHEN q.kind='TRIAL' THEN 'CALIBRATION'
               WHEN a.kind IN ('TURN','ANSWER') THEN 'TURN'
               WHEN a.kind IN ('REVIEW_COMPOSE','FEEDBACK') THEN 'FEEDBACK'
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
    List<RunDay> runDays(long ws, Instant start, Instant end);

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

    /** How the end of a claim settles a call it left open. */
    String SETTLE = """
            UPDATE llm_usage_event
               SET call_state = 'SETTLED', measurement_verification = 'UNVERIFIABLE', pricing_state = 'UNPRICED',
                   cost_usd = NULL, unreported_calls = 1
            """;

    /** A leased run as a claim returns it. */
    interface LeaseRow {
        UUID getId();

        long getWorkspaceId();

        String getKind();

        String getBand();

        String getConcurrencyKey();

        int getAttempt();

        int getLeaseEpoch();

        Instant getLeasedAt();

        Instant getLeasedUntil();

        @Nullable
        Instant getDeadline();

        /** Seconds from the run's {@code available_at} to this claim, both on the database clock. */
        double getWaitedSeconds();
    }

    /** Read questions in ledger order. Inline it so lookups use the run key. */
    String TURN_STIMULI = """
            WITH turn_stimuli AS NOT MATERIALIZED (
                SELECT t.run_id, t.workspace_id, e.seq
                  FROM conversation_turn t
                  JOIN conversation_entry e ON e.turn_id = t.id AND e.workspace_id = t.workspace_id
                 WHERE e.kind = 'USER'
            )
            """;

    /** Questions keep conversation ledger order, and other subjects keep age order. */
    String SUBJECT_PREDECESSOR = """
            COALESCE((SELECT earlier.seq < question.seq
                        FROM turn_stimuli earlier
                        JOIN turn_stimuli question ON question.run_id = r.id AND question.workspace_id = r.workspace_id
                       WHERE earlier.run_id = s.id AND earlier.workspace_id = s.workspace_id),
                     (s.created_at, s.id) < (r.created_at, r.id))
            """;

    /** No run of this subject is leased or queued ahead of this one. */
    String FIRST_OF_SUBJECT = """
            NOT EXISTS (SELECT 1 FROM agent_run s
                        WHERE s.workspace_id IS NOT DISTINCT FROM r.workspace_id AND s.concurrency_key = r.concurrency_key
                          AND (s.state = 'LEASED' OR (s.state = 'QUEUED' AND (""" + SUBJECT_PREDECESSOR + """
                          ))))
            """;

    String CONVERSATION_CLOCK = "COALESCE(CAST(:#{#time.replayNow()} AS timestamptz), clock_timestamp())";

    String START_WINDOW = """
            CASE WHEN r.available_at + make_interval(secs => r.start_within_seconds) <= clock_timestamp()
                THEN 'ELAPSED' ELSE 'OPEN' END
            """;

    String PAST_DEADLINE = "(r.deadline IS NOT NULL AND r.deadline <= CASE WHEN r.kind = 'TURN' THEN "
            + CONVERSATION_CLOCK + " ELSE clock_timestamp() END)";

    String WITHIN_START_LIMITS = "  AND NOT " + PAST_DEADLINE + "\n  AND " + START_WINDOW + " = 'OPEN'\n";

    String READY_SUBJECT = """
            FROM agent_run r
            LEFT JOIN workspace w ON w.id = r.workspace_id AND w.status = 'ACTIVE'
            LEFT JOIN (SELECT workspace_id, count(*) AS leased FROM agent_run WHERE state = 'LEASED'
                       GROUP BY workspace_id) busy ON busy.workspace_id IS NOT DISTINCT FROM r.workspace_id
            WHERE (r.workspace_id IS NULL OR w.id IS NOT NULL)
              AND r.state = 'QUEUED' AND r.available_at <= clock_timestamp()
              AND\s""" + FIRST_OF_SUBJECT;

    /** A due run that is first of its subject remains eligible only until its deadline or start window elapses. */
    String CLAIMABLE = READY_SUBJECT + WITHIN_START_LIMITS;

    /** A deferred run waits for its {@code deferred_until}; the run gauges still count it as due. */
    String NOT_DEFERRED = """
              AND (r.deferred_until IS NULL OR r.deferred_until <= clock_timestamp())
            """;

    /**
     * Dispatch, wakeups and both claims offer the same sandbox work. The maintenance barrier stops all four during
     * a migration. The run gauges still count due runs of both holders.
     */
    String SANDBOX_OFFER =
            CLAIMABLE + NOT_DEFERRED + "  AND r.holder = 'SANDBOX' AND " + MaintenanceBarrier.LIFTED + "\n";

    /** A new measurement attempt competes from the time it becomes ready again. The subject's order still uses creation. */
    String ORDER_AGE = """
            CASE WHEN r.kind IN ('REVIEW', 'DRAFT_REPORT') THEN (""" + DUE_SINCE + """
                 ) ELSE r.created_at END
            """;

    String ORDER = "ORDER BY " + EFFECTIVE_BAND + ", COALESCE(busy.leased, 0), " + REVIEW_SOURCE + ", "
            + EVENT_FRESHNESS + ", " + ORDER_AGE + ", r.id\n";

    /** Dispatch order within the readable jobs of this workspace. This read takes no claim. */
    @Query(value = TURN_STIMULI + "SELECT r.id " + SANDBOX_OFFER + """
              AND r.workspace_id=:ws AND r.id=ANY(CAST(:ids AS uuid[]))
              AND r.hold_reason IS DISTINCT FROM 'BUDGET'
            """ + ORDER + " LIMIT :limit", nativeQuery = true)
    List<UUID> nextVisible(
            long ws, UUID[] ids, int limit, long agingSeconds, @Param("time") AgentRunTiming.Reading time);

    String PICK_ONE = """
            LIMIT 1 FOR UPDATE OF r SKIP LOCKED
            """;

    String CLAIM_ORDER = ORDER + PICK_ONE;

    /** The lease a claim or a renewal gives: a person waits on a turn, so it is taken back sooner. */
    String LEASE_SECONDS = "CASE WHEN r.kind = 'TURN' THEN :turnTtlSeconds ELSE :ttlSeconds END";

    String LEASE_INTERVAL = "make_interval(secs => " + LEASE_SECONDS + ")";

    /** A server run's lease ends at its deadline at the latest; the reaper then ends the run. */
    String SERVER_LEASE_CAP = "CASE WHEN r.holder = 'SERVER' THEN LEAST(";

    /** A queued run that the claim would offer, as the dispatch of sandboxes reads it. */
    interface DueRow {
        UUID getId();

        long getWorkspaceId();

        String getKind();

        String getConcurrencyKey();
    }

    /**
     * The queued runs of these kinds that the claim would offer next, in its order, without leasing them: the dispatch
     * starts their sandboxes, and each sandbox claims its own run.
     */
    @WorkspaceAgnostic("The dispatch reads the due runs of every workspace, in the claim's fair-share order")
    @Query(value = TURN_STIMULI + """
            SELECT r.id AS id, COALESCE(r.workspace_id, 0) AS "workspaceId", r.kind AS kind,
                   r.concurrency_key AS "concurrencyKey"
            """ + SANDBOX_OFFER + """
                AND r.kind IN (:kinds)
            """ + ORDER + """
            LIMIT :limit OFFSET :offset
            """, nativeQuery = true)
    List<DueRow> findDue(
            @Param("kinds") Collection<String> kinds,
            @Param("offset") int offset,
            @Param("limit") int limit,
            @Param("agingSeconds") long agingSeconds,
            @Param("time") AgentRunTiming.Reading time);

    /**
     * The queued runs of these kinds and subjects that a claim would offer now, in no order: a replica wakes the
     * {@code next} requests of these subjects that wait.
     */
    @WorkspaceAgnostic(
            "A replica holds the waiting requests of every workspace; each woken request claims its own subject")
    @Query(value = TURN_STIMULI + """
            SELECT r.id AS id, COALESCE(r.workspace_id, 0) AS "workspaceId", r.kind AS kind,
                   r.concurrency_key AS "concurrencyKey"
            """ + SANDBOX_OFFER + """
                AND r.kind IN (:kinds) AND r.concurrency_key IN (:subjectKeys)
                AND (r.workspace_id IN (:workspaceIds) OR (r.workspace_id IS NULL AND 0 IN (:workspaceIds)))
            """, nativeQuery = true)
    List<DueRow> findDueOfSubjects(
            @Param("kinds") Collection<String> kinds,
            @Param("workspaceIds") Collection<Long> workspaceIds,
            @Param("subjectKeys") Collection<String> subjectKeys,
            @Param("time") AgentRunTiming.Reading time);

    /** The write of a claim; the start limits that it repeats follow it. */
    String LEASE_WRITE = """
            , lease_time AS MATERIALIZED (SELECT id, clock_timestamp() AS leased_at FROM picked)
            UPDATE agent_run r SET state = 'LEASED', lease_epoch = r.lease_epoch + 1, hold_reason = NULL, deferred_until = NULL,
                   reap_failures = 0, reap_failed_at = NULL, reap_retry_at = NULL,
                   leased_until =\s""" + SERVER_LEASE_CAP + "lease_time.leased_at + " + LEASE_INTERVAL
            + ", r.deadline) ELSE lease_time.leased_at + " + LEASE_INTERVAL + """
             END,
                   started_at = COALESCE(r.started_at, lease_time.leased_at)
              FROM lease_time WHERE r.id = lease_time.id
            """;

    String LEASE_RETURNING = """
            RETURNING r.id AS id, COALESCE(r.workspace_id, 0) AS "workspaceId", r.kind AS kind, r.band AS band,
                      r.concurrency_key AS "concurrencyKey", r.attempt AS attempt, r.lease_epoch AS "leaseEpoch",
                      lease_time.leased_at AS "leasedAt", r.leased_until AS "leasedUntil", r.deadline AS deadline,
                      EXTRACT(EPOCH FROM lease_time.leased_at - r.available_at)::double precision AS "waitedSeconds"
            """;

    // The start limit can pass while the claim orders its candidates and locks the picked row.
    String LEASE = LEASE_WRITE + WITHIN_START_LIMITS + LEASE_RETURNING;

    /** A server run uses the database clock for both limits. */
    String SERVER_WITHIN_START_LIMITS = """
              AND (r.deadline IS NULL OR r.deadline > clock_timestamp())
              AND (r.start_within_seconds IS NULL
                   OR r.available_at + make_interval(secs => r.start_within_seconds) > clock_timestamp())
            """;

    // The start limit can pass while the claim waits for the run's row lock.
    String SERVER_LEASE = LEASE_WRITE + SERVER_WITHIN_START_LIMITS + LEASE_RETURNING;

    @WorkspaceAgnostic("The claim offers the queued runs of every workspace, in fair-share order")
    @Query(
            value = TURN_STIMULI + ", picked AS (SELECT r.id " + SANDBOX_OFFER + """
                AND r.kind IN (:kinds)
                AND (:#{#excluded.isEmpty()} OR r.id NOT IN (:excluded))
            """ + CLAIM_ORDER + ")" + LEASE,
            nativeQuery = true)
    Optional<LeaseRow> claim(
            @Param("kinds") Collection<String> kinds,
            @Param("excluded") Collection<UUID> excluded,
            @Param("ttlSeconds") long ttlSeconds,
            @Param("turnTtlSeconds") long turnTtlSeconds,
            @Param("agingSeconds") long agingSeconds,
            @Param("time") AgentRunTiming.Reading time);

    /** Only the first run of this subject can be eligible, so there is no fleet order to apply. */
    @Query(
            value = TURN_STIMULI + ", picked AS (SELECT r.id " + SANDBOX_OFFER + """
                AND r.workspace_id IS NOT DISTINCT FROM NULLIF(:workspaceId, 0) AND r.concurrency_key = :concurrencyKey AND r.kind IN (:kinds)
            """ + PICK_ONE + ")" + LEASE,
            nativeQuery = true)
    Optional<LeaseRow> claimSubject(
            @Param("workspaceId") long workspaceId,
            @Param("concurrencyKey") String concurrencyKey,
            @Param("kinds") Collection<String> kinds,
            @Param("ttlSeconds") long ttlSeconds,
            @Param("turnTtlSeconds") long turnTtlSeconds,
            @Param("time") AgentRunTiming.Reading time);

    /**
     * Exactly this server run, when its owner's order reached it: queued, due, not deferred, within its limits and
     * outside a migration, and no run of its subject is leased. Its owner holds the owner lock and orders the subject.
     * The caller checked the run's authority before ({@link AgentRuns#claimServer}).
     */
    @Query(
            value = """
            WITH picked AS (SELECT r.id FROM agent_run r
                WHERE r.id = :runId AND r.workspace_id IS NOT DISTINCT FROM NULLIF(:workspaceId, 0) AND r.holder = 'SERVER'
                  AND r.state = 'QUEUED' AND r.available_at <= clock_timestamp()
                  AND NOT EXISTS (SELECT 1 FROM agent_run s
                                  WHERE s.workspace_id IS NOT DISTINCT FROM r.workspace_id
                                    AND s.concurrency_key = r.concurrency_key AND s.state = 'LEASED')
            """ + SERVER_WITHIN_START_LIMITS + NOT_DEFERRED + "  AND " + MaintenanceBarrier.LIFTED + "\n"
                    + PICK_ONE
                    + ")" + SERVER_LEASE,
            nativeQuery = true)
    Optional<LeaseRow> claimServer(
            @Param("runId") UUID runId,
            @Param("workspaceId") long workspaceId,
            @Param("ttlSeconds") long ttlSeconds,
            @Param("turnTtlSeconds") long turnTtlSeconds);

    /** The kind and authorization stamp of a server run, read without loading the run. */
    interface ServerStamp {
        AgentRunKind getKind();

        AuthorizationStamp getStamp();

        @Nullable
        Long getAccountId();
    }

    @Query(
            "SELECT r.kind AS kind, r.authorizationStamp AS stamp, r.accountId AS accountId FROM AgentRun r WHERE r.id = :id"
                    + " AND (r.workspaceId = :workspaceId OR (r.workspaceId IS NULL AND :workspaceId = 0))"
                    + " AND r.holder = de.tum.cit.aet.hephaestus.agentruns.run.AgentRunHolder.SERVER")
    Optional<ServerStamp> findServerStamp(@Param("id") UUID id, @Param("workspaceId") long workspaceId);

    /** The kind of a server run; empty for a sandbox run. */
    @Query(value = """
            SELECT kind FROM agent_run
             WHERE id = :runId AND workspace_id IS NOT DISTINCT FROM NULLIF(:workspaceId, 0) AND holder = 'SERVER'
            """, nativeQuery = true)
    Optional<String> findServerKind(@Param("runId") UUID runId, @Param("workspaceId") long workspaceId);

    String KIND_CLAIM_LOCK = "hashtextextended('agent-run-claim:' || :kind, 0)";

    /** Serialises the capped claims of one kind until the transaction ends ({@link AgentRuns#claimCapped}). */
    @WorkspaceAgnostic("A kind's cap holds across every workspace")
    @Query(value = "SELECT 1 FROM (SELECT pg_advisory_xact_lock(" + KIND_CLAIM_LOCK + ")) held", nativeQuery = true)
    int lockKindClaims(@Param("kind") String kind);

    /** A subject pull skips a busy cap lock instead of waiting while it holds its sandbox row. */
    @WorkspaceAgnostic("A kind's cap holds across every workspace")
    @Query(value = "SELECT pg_try_advisory_xact_lock(" + KIND_CLAIM_LOCK + ")", nativeQuery = true)
    boolean tryLockKindClaims(@Param("kind") String kind);

    @WorkspaceAgnostic("A kind's cap counts its leased runs in every workspace")
    @Query(value = "SELECT count(*) FROM agent_run WHERE kind = :kind AND state = 'LEASED'", nativeQuery = true)
    int countLeased(@Param("kind") String kind);

    /** The runs of one kind, band, state and hold that have not ended, as the sampler reads them. */
    interface OpenRow {
        String getKind();

        String getBand();

        String getState();

        @Nullable
        String getHoldReason();

        long getRuns();

        /** Of these runs, the ones that {@link AgentRunRepository#CLAIMABLE} offers without a hold in force. */
        long getDue();

        /** Seconds since the oldest due one became due; 0 when none is due. */
        long getOldestDueSeconds();

        long getFirstFailureSeconds();
    }

    /**
     * One pass over the runs that have not ended, for the run gauges ({@link AgentRunSampler}). The counts take every
     * open run. A run is due when {@link AgentRunRepository#CLAIMABLE} offers it without a hold in force, so a run that no claim may take, such
     * as one of a suspended workspace, never reads as a stalled queue. A run whose source hold ran out waits for
     * capacity until its next question, so it reads as due and without that hold.
     */
    @WorkspaceAgnostic("The runs of the whole instance; the gauges name no workspace")
    @Query(value = TURN_STIMULI + """
            SELECT o.kind AS "kind", o.band AS "band", o.state AS "state",
                   CASE WHEN o.hold_reason IN ('SOURCE', 'SOURCE_PAUSED') AND due.id IS NOT NULL THEN NULL ELSE o.hold_reason END
                       AS "holdReason",
                   count(*) AS "runs",
                   count(due.id) AS "due",
                   COALESCE(floor(EXTRACT(EPOCH FROM clock_timestamp() - min(o.available_at)
                       FILTER (WHERE due.id IS NOT NULL))), 0)::bigint
                       AS "oldestDueSeconds",
                   COALESCE(floor(EXTRACT(EPOCH FROM min(o.reap_failed_at))), 0)::bigint AS "firstFailureSeconds"
              FROM agent_run o
              LEFT JOIN (SELECT r.id AS id
            """ + CLAIMABLE + """
                          AND (r.hold_reason IS NULL OR r.hold_reason IN ('SOURCE', 'SOURCE_PAUSED')
                               OR (r.hold_reason = 'MODEL_POOL' AND r.deferred_until <= clock_timestamp()))
                        ) due ON due.id = o.id
             WHERE o.state <> 'ENDED'
             GROUP BY 1, 2, 3, 4
            """, nativeQuery = true)
    List<OpenRow> open(@Param("time") AgentRunTiming.Reading time);

    @Query(
            value = """
            UPDATE agent_run r SET leased_until =\s""" + SERVER_LEASE_CAP + "clock_timestamp() + " + LEASE_INTERVAL
                    + ", r.deadline) ELSE clock_timestamp() + " + LEASE_INTERVAL + """
             END
             WHERE id = :runId AND workspace_id IS NOT DISTINCT FROM NULLIF(:workspaceId, 0) AND lease_epoch = :epoch AND state = 'LEASED'
               AND leased_until > clock_timestamp() AND NOT\s""" + PAST_DEADLINE + """
            RETURNING leased_until
            """,
            nativeQuery = true)
    Optional<Instant> renew(
            @Param("runId") UUID runId,
            @Param("workspaceId") long workspaceId,
            @Param("epoch") int epoch,
            @Param("ttlSeconds") long ttlSeconds,
            @Param("turnTtlSeconds") long turnTtlSeconds,
            @Param("time") AgentRunTiming.Reading time);

    /**
     * Moves an open run's deadline to {@code by} unless it is earlier already ({@link AgentRuns#endBy}). A leased
     * server run's lease ends there too.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE agent_run SET deadline = LEAST(COALESCE(deadline, :by), :by),
                   leased_until = CASE WHEN holder = 'SERVER' AND state = 'LEASED' THEN LEAST(leased_until, :by)
                                       ELSE leased_until END
             WHERE id = :runId AND workspace_id IS NOT DISTINCT FROM NULLIF(:workspaceId, 0) AND state <> 'ENDED'
            """, nativeQuery = true)
    int endBy(@Param("runId") UUID runId, @Param("workspaceId") long workspaceId, @Param("by") Instant by);

    /**
     * {@link #endBy} for the claim that still holds the run ({@link AgentRuns#limit}). A server run's lease ends there
     * too.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE agent_run r SET deadline = LEAST(COALESCE(deadline, :by), :by),
                   leased_until =\s""" + SERVER_LEASE_CAP + """
            leased_until, :by) ELSE leased_until END
             WHERE id = :runId AND workspace_id IS NOT DISTINCT FROM NULLIF(:workspaceId, 0) AND lease_epoch = :epoch AND state = 'LEASED'
            """, nativeQuery = true)
    int limit(
            @Param("runId") UUID runId,
            @Param("workspaceId") long workspaceId,
            @Param("epoch") int epoch,
            @Param("by") Instant by);

    /** Moves the queued sandbox runs of one kind from one subject to another ({@link AgentRuns#moveQueued}). */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE agent_run SET concurrency_key = :to
             WHERE workspace_id IS NOT DISTINCT FROM NULLIF(:workspaceId, 0) AND kind = :kind AND concurrency_key = :from AND state = 'QUEUED'
               AND holder = 'SANDBOX'
            """, nativeQuery = true)
    int moveQueued(
            @Param("workspaceId") long workspaceId,
            @Param("kind") String kind,
            @Param("from") String from,
            @Param("to") String to);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE agent_run SET state = 'QUEUED', leased_until = NULL,
                   reap_failures = 0, reap_failed_at = NULL, reap_retry_at = NULL,
                   deadline = CASE WHEN kind IN ('REVIEW_COMPOSE', 'DRAFT_REPORT') OR holder = 'SERVER' THEN deadline ELSE NULL END, attempt = attempt + :spent,
                   available_at = clock_timestamp() + make_interval(secs => :delaySeconds), hold_reason = :hold
             WHERE id = :runId AND workspace_id IS NOT DISTINCT FROM NULLIF(:workspaceId, 0) AND lease_epoch = :epoch AND state = 'LEASED'
            """, nativeQuery = true)
    int requeue(
            @Param("runId") UUID runId,
            @Param("workspaceId") long workspaceId,
            @Param("epoch") int epoch,
            @Param("spent") int spent,
            @Param("delaySeconds") long delaySeconds,
            @Param("hold") @Nullable String hold);

    /** A deferred run, as {@link #defer} left it: its kind, its subject and how long it has been due. */
    interface DeferredRow {
        String getKind();

        String getConcurrencyKey();

        double getDueSeconds();
    }

    /**
     * The holder's requeue of a run that it could not start ({@link AgentRuns#defer}): {@code available_at} stays, and
     * no claim takes the run for {@code :waitSeconds}.
     */
    @Query(value = """
            UPDATE agent_run SET state = 'QUEUED', leased_until = NULL,
                   reap_failures = 0, reap_failed_at = NULL, reap_retry_at = NULL,
                   deadline = CASE WHEN kind IN ('REVIEW_COMPOSE', 'DRAFT_REPORT') OR holder = 'SERVER' THEN deadline ELSE NULL END,
                   deferred_until = clock_timestamp() + make_interval(secs => :waitSeconds), hold_reason = :hold
             WHERE id = :runId AND workspace_id IS NOT DISTINCT FROM NULLIF(:workspaceId, 0) AND lease_epoch = :epoch AND state = 'LEASED'
            RETURNING kind AS kind, concurrency_key AS "concurrencyKey",
                      EXTRACT(EPOCH FROM clock_timestamp() - available_at)::double precision AS "dueSeconds"
            """, nativeQuery = true)
    Optional<DeferredRow> defer(
            @Param("runId") UUID runId,
            @Param("workspaceId") long workspaceId,
            @Param("epoch") int epoch,
            @Param("waitSeconds") long waitSeconds,
            @Param("hold") @Nullable String hold);

    @Modifying
    @Query(value = """
            UPDATE agent_run SET started_at = clock_timestamp()
            WHERE id = :runId AND workspace_id = :workspaceId AND lease_epoch = :epoch
              AND kind IN ('REVIEW_COMPOSE', 'REVIEW') AND state = 'LEASED' AND leased_until > clock_timestamp()
            """, nativeQuery = true)
    int restartCompositionPlan(
            @Param("runId") UUID runId, @Param("workspaceId") long workspaceId, @Param("epoch") int epoch);

    /**
     * A holder's end. It keeps the caller's persistence context: a holder ends its run with its domain row, and the
     * row's later writes in the same transaction must not land on a detached entity.
     */
    @Modifying(flushAutomatically = true)
    @Query(value = """
            UPDATE agent_run SET state = 'ENDED', leased_until = NULL, hold_reason = NULL, stop_reason = :reason,
                   reap_failures = 0, reap_failed_at = NULL, reap_retry_at = NULL,
                   ended_at = clock_timestamp()
             WHERE id = :runId AND workspace_id IS NOT DISTINCT FROM NULLIF(:workspaceId, 0) AND lease_epoch = :epoch AND state = 'LEASED'
            """, nativeQuery = true)
    int end(
            @Param("runId") UUID runId,
            @Param("workspaceId") long workspaceId,
            @Param("epoch") int epoch,
            @Param("reason") String reason);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE agent_run SET state = 'ENDED', leased_until = NULL, hold_reason = NULL, deferred_until = NULL, stop_reason = 'CANCELLED',
                   reap_failures = 0, reap_failed_at = NULL, reap_retry_at = NULL,
                   ended_at = clock_timestamp()
             WHERE id = :runId AND workspace_id IS NOT DISTINCT FROM NULLIF(:workspaceId, 0) AND state <> 'ENDED'
            """, nativeQuery = true)
    int cancel(@Param("runId") UUID runId, @Param("workspaceId") long workspaceId);

    @WorkspaceAgnostic("A fleet-wide verdict ends the runs it selected in every workspace")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE agent_run SET state = 'ENDED', leased_until = NULL, hold_reason = NULL, deferred_until = NULL, stop_reason = 'CANCELLED',
                   reap_failures = 0, reap_failed_at = NULL, reap_retry_at = NULL,
                   ended_at = clock_timestamp()
             WHERE id IN (:runIds) AND state <> 'ENDED' AND holder = 'SANDBOX'
            """, nativeQuery = true)
    int cancelAll(@Param("runIds") Collection<UUID> runIds);

    @WorkspaceAgnostic("An account's personal answers and their calls have no workspace")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            WITH cancelled AS (
                UPDATE agent_run SET state = 'ENDED', leased_until = NULL, hold_reason = NULL, deferred_until = NULL,
                       reap_failures = 0, reap_failed_at = NULL, reap_retry_at = NULL,
                       stop_reason = 'CANCELLED', ended_at = clock_timestamp()
                 WHERE workspace_id IS NULL AND account_id = :accountId AND state <> 'ENDED'
                RETURNING id
            )
            """ + SETTLE + """
             WHERE workspace_id IS NULL AND payer_account_id = :accountId AND call_state = 'OPEN'
               AND run_id IN (SELECT id FROM cancelled)
            """, nativeQuery = true)
    int cancelPersonalAnswers(@Param("accountId") long accountId);

    /** Holds a queued run until {@code delaySeconds} from now; a leased or ended run has no hold. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE agent_run SET available_at = clock_timestamp() + make_interval(secs => :delaySeconds), hold_reason = :hold
             WHERE id = :runId AND workspace_id IS NOT DISTINCT FROM NULLIF(:workspaceId, 0) AND state = 'QUEUED'
            """, nativeQuery = true)
    int hold(
            @Param("runId") UUID runId,
            @Param("workspaceId") long workspaceId,
            @Param("hold") String hold,
            @Param("delaySeconds") long delaySeconds);

    /** Offers now the workspace's queued sandbox runs that {@code hold} held; a retry's backoff stays. */
    // A list result runs as a query, which neither flushes nor clears; Hibernate flushes before a native statement.
    // So a run loaded earlier in the caller's transaction keeps its stale hold until it is read again.
    @Query(value = """
            UPDATE agent_run SET available_at = clock_timestamp(), hold_reason = NULL
             WHERE workspace_id IS NOT DISTINCT FROM NULLIF(:workspaceId, 0) AND state = 'QUEUED' AND hold_reason = :hold
               AND holder = 'SANDBOX'
            RETURNING kind
            """, nativeQuery = true)
    List<String> releaseHolds(@Param("workspaceId") long workspaceId, @Param("hold") String hold);

    /**
     * Holds the lease against every concurrent requeue, end or reap until the caller's transaction ends: an update of
     * the row waits for this share lock.
     */
    @Query(value = """
            SELECT 1 FROM agent_run
             WHERE id = :runId AND workspace_id IS NOT DISTINCT FROM NULLIF(:workspaceId, 0) AND lease_epoch = :epoch AND state = 'LEASED'
               AND leased_until > clock_timestamp()
               FOR SHARE
            """, nativeQuery = true)
    Optional<Integer> lockCurrent(
            @Param("runId") UUID runId, @Param("workspaceId") long workspaceId, @Param("epoch") int epoch);

    interface ConversationHandoffRow {
        Instant getLeasedUntil();

        @Nullable
        Instant getDeadline();
    }

    /** Locks the run after its turn. The caller reads the clocks after any wait for this lock. */
    @Query(value = """
            SELECT leased_until AS "leasedUntil", deadline FROM agent_run
            WHERE id = :runId AND workspace_id = :workspaceId AND lease_epoch = :epoch
              AND state = 'LEASED' AND kind = 'TURN'
            FOR NO KEY UPDATE
            """, nativeQuery = true)
    Optional<ConversationHandoffRow> lockConversationHandoff(
            @Param("runId") UUID runId, @Param("workspaceId") long workspaceId, @Param("epoch") int epoch);

    @Query(value = """
            SELECT 1 FROM agent_run
             WHERE id = :runId AND workspace_id IS NOT DISTINCT FROM NULLIF(:workspaceId, 0) AND lease_epoch = :epoch AND state = 'LEASED'
               AND leased_until > clock_timestamp()
            """, nativeQuery = true)
    Optional<Integer> findCurrent(
            @Param("runId") UUID runId, @Param("workspaceId") long workspaceId, @Param("epoch") int epoch);

    /**
     * A run whose lease expired. Not locked: its kind's domain row is locked first, and the reaper's conditional write
     * then decides which replica takes it back.
     */
    interface ExpiredRow {
        UUID getId();

        long getWorkspaceId();

        String getKind();

        String getConcurrencyKey();

        int getAttempt();

        int getLeaseEpoch();

        boolean getPastDeadline();

        String getState();

        int getReapFailures();
    }

    @WorkspaceAgnostic("The reaper takes back expired leases in every workspace; each row carries its workspace")
    @Query(value = """
            SELECT id, COALESCE(workspace_id, 0) AS "workspaceId", kind, concurrency_key AS "concurrencyKey", attempt,
                   lease_epoch AS "leaseEpoch", r.state, r.reap_failures AS "reapFailures",
            """ + PAST_DEADLINE + """
                   AS "pastDeadline"
              FROM agent_run r WHERE kind = :kind AND state = 'LEASED'
               AND (leased_until < clock_timestamp() OR\s""" + PAST_DEADLINE + """
               )
               AND (r.reap_retry_at IS NULL OR r.reap_retry_at <= clock_timestamp())
             ORDER BY LEAST(leased_until, COALESCE(deadline, leased_until)), id LIMIT 1 OFFSET :unwritten
            """, nativeQuery = true)
    Optional<ExpiredRow> findExpired(
            @Param("kind") String kind, @Param("unwritten") int unwritten, @Param("time") AgentRunTiming.Reading time);

    String OVERDUE_QUEUED = "r.state = 'QUEUED' AND (" + PAST_DEADLINE + " OR (" + START_WINDOW + " = 'ELAPSED' AND "
            + FIRST_OF_SUBJECT + "))";

    @WorkspaceAgnostic("The reaper ends queued runs past their deadline or start window in every workspace")
    @Query(value = TURN_STIMULI + """
            SELECT r.id, COALESCE(r.workspace_id, 0) AS "workspaceId", r.kind, r.concurrency_key AS "concurrencyKey", r.attempt,
                   r.lease_epoch AS "leaseEpoch", r.state, r.reap_failures AS "reapFailures",
            """ + PAST_DEADLINE + """
                   AS "pastDeadline"
              FROM agent_run r WHERE r.kind = :kind AND (""" + OVERDUE_QUEUED + """
               )
               AND (r.reap_retry_at IS NULL OR r.reap_retry_at <= clock_timestamp())
             ORDER BY r.available_at, r.id LIMIT 1 OFFSET :unwritten
            """, nativeQuery = true)
    Optional<ExpiredRow> findOverdueQueued(
            @Param("kind") String kind, @Param("unwritten") int unwritten, @Param("time") AgentRunTiming.Reading time);

    String EXPIRED = """
             WHERE id = :runId AND workspace_id IS NOT DISTINCT FROM NULLIF(:workspaceId, 0) AND lease_epoch = :epoch
               AND ((state = 'LEASED' AND (leased_until < clock_timestamp() OR\s""" + PAST_DEADLINE + """
                    ))
                    OR (state = 'QUEUED' AND id IN (SELECT r.id FROM agent_run r WHERE r.id = :runId AND (""" + OVERDUE_QUEUED + """
               ))))
            """;

    interface RetryRow {
        Instant getFailedAt();

        Instant getRetryAt();

        boolean getPersistent();
    }

    /** After rollback, only one replica can schedule the next try for this failure of this claim. */
    @Query(value = TURN_STIMULI + """
            UPDATE agent_run r SET reap_failures = reap_failures + 1,
                   reap_failed_at = COALESCE(reap_failed_at, clock_timestamp()),
                   reap_retry_at = clock_timestamp() + make_interval(secs => LEAST(900, 30 * power(2, LEAST(reap_failures, 5))))
            """ + EXPIRED + """
               AND state = :state AND reap_failures = :failures
            RETURNING reap_failed_at AS "failedAt", reap_retry_at AS "retryAt",
                      reap_failed_at <= clock_timestamp() - interval '1 hour' AS "persistent"
            """, nativeQuery = true)
    Optional<RetryRow> retryReap(
            @Param("runId") UUID runId,
            @Param("workspaceId") long workspaceId,
            @Param("epoch") int epoch,
            @Param("state") String state,
            @Param("failures") int failures,
            @Param("time") AgentRunTiming.Reading time);

    /** The reaper's write: the expired holder's epoch fences it, so a renewal that won the race keeps its lease. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE agent_run r SET state = 'QUEUED', leased_until = NULL,
                   reap_failures = 0, reap_failed_at = NULL, reap_retry_at = NULL,
                   deadline = CASE WHEN kind = 'DRAFT_REPORT' OR holder = 'SERVER' THEN deadline END, attempt = attempt + 1,
                   available_at = clock_timestamp() + make_interval(secs => :delaySeconds)
             WHERE id = :runId AND workspace_id IS NOT DISTINCT FROM NULLIF(:workspaceId, 0) AND lease_epoch = :epoch AND state = 'LEASED'
               AND leased_until < clock_timestamp() AND NOT\s""" + PAST_DEADLINE, nativeQuery = true)
    int requeueExpired(
            @Param("runId") UUID runId,
            @Param("workspaceId") long workspaceId,
            @Param("epoch") int epoch,
            @Param("delaySeconds") long delaySeconds,
            @Param("time") AgentRunTiming.Reading time);

    /** Ends only the still-expired lease, spending its attempt once before its successor is inserted. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE agent_run r SET state = 'ENDED', leased_until = NULL, hold_reason = NULL, stop_reason = 'CANCELLED',
                   reap_failures = 0, reap_failed_at = NULL, reap_retry_at = NULL,
                   attempt = attempt + 1, ended_at = clock_timestamp()
             WHERE id = :runId AND workspace_id IS NOT DISTINCT FROM NULLIF(:workspaceId, 0) AND lease_epoch = :epoch AND state = 'LEASED'
               AND leased_until < clock_timestamp() AND NOT\s""" + PAST_DEADLINE, nativeQuery = true)
    int endExpiredForContinuation(
            @Param("runId") UUID runId,
            @Param("workspaceId") long workspaceId,
            @Param("epoch") int epoch,
            @Param("time") AgentRunTiming.Reading time);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = TURN_STIMULI + """
            UPDATE agent_run r SET state = 'ENDED', leased_until = NULL, hold_reason = NULL, deferred_until = NULL, stop_reason = :reason,
                   reap_failures = 0, reap_failed_at = NULL, reap_retry_at = NULL,
                   attempt = attempt + CASE WHEN state = 'LEASED' THEN 1 ELSE 0 END, ended_at = clock_timestamp()
            """ + EXPIRED, nativeQuery = true)
    int endExpired(
            @Param("runId") UUID runId,
            @Param("workspaceId") long workspaceId,
            @Param("epoch") int epoch,
            @Param("reason") String reason,
            @Param("time") AgentRunTiming.Reading time);

    /**
     * Settles the model calls that the claim {@code epoch} left open: each ends unverifiable and unpriced, never at zero
     * cost. The caller writes the run's end or requeue in the same transaction. A call that returns later measures its
     * row again ({@code LlmUsageRecorder#complete}).
     *
     * @return how many calls were settled
     */
    @Modifying(flushAutomatically = true)
    @Query(value = SETTLE + """
             WHERE run_id = :runId AND workspace_id IS NOT DISTINCT FROM NULLIF(:workspaceId, 0) AND lease_epoch = :epoch AND call_state = 'OPEN'
            """, nativeQuery = true)
    int settleOpenCalls(@Param("runId") UUID runId, @Param("workspaceId") long workspaceId, @Param("epoch") int epoch);

    /** {@link #settleOpenCalls} for every claim of a run that someone other than its holder ends. */
    @Modifying(flushAutomatically = true)
    @Query(value = SETTLE + """
             WHERE run_id IN (:runIds) AND workspace_id IS NOT DISTINCT FROM NULLIF(:workspaceId, 0) AND call_state = 'OPEN'
            """, nativeQuery = true)
    int settleCancelledCalls(@Param("runIds") Collection<UUID> runIds, @Param("workspaceId") long workspaceId);

    /** {@link #settleCancelledCalls} for sandbox runs that a fleet-wide verdict ends in every workspace. */
    @WorkspaceAgnostic("A fleet-wide verdict ends the runs it selected in every workspace")
    @Modifying(flushAutomatically = true)
    @Query(value = SETTLE + """
             WHERE run_id IN (SELECT id FROM agent_run WHERE id IN (:runIds) AND holder = 'SANDBOX') AND call_state = 'OPEN'
            """, nativeQuery = true)
    int settleOpenCallsOfRuns(@Param("runIds") Collection<UUID> runIds);

    @WorkspaceAgnostic("The wake names only a run kind; every claimer reads the queue through the claim")
    @Query(value = "SELECT 1 FROM (SELECT pg_notify(:channel, :kind)) sent", nativeQuery = true)
    int notifyQueued(@Param("channel") String channel, @Param("kind") String kind);

    /** Whether the claim already ended with this outcome; read from the table, never from a cached entity. */
    @Query(value = """
            SELECT EXISTS (SELECT 1 FROM agent_run WHERE id = :runId AND workspace_id IS NOT DISTINCT FROM NULLIF(:workspaceId, 0)
                             AND state = 'ENDED' AND stop_reason = :reason AND lease_epoch = :epoch)
            """, nativeQuery = true)
    boolean endedBy(
            @Param("runId") UUID runId,
            @Param("workspaceId") long workspaceId,
            @Param("epoch") int epoch,
            @Param("reason") String reason);

    @Query(
            "SELECT r FROM AgentRun r WHERE r.id = :id AND (r.workspaceId = :workspaceId OR (r.workspaceId IS NULL AND :workspaceId = 0))")
    Optional<AgentRun> findByRef(@Param("id") UUID id, @Param("workspaceId") long workspaceId);

    /** The columns of {@link FactsRow}, in its order. */
    String FACTS = """
            SELECT id, kind, band, concurrency_key, state, lease_epoch, attempt, available_at, hold_reason, deadline,
                   created_at, started_at
              FROM agent_run
            """;

    /** A run's facts, read from the row: a native write of this transaction is not in the persistence context. */
    record FactsRow(
            UUID id,
            String kind,
            String band,
            String concurrencyKey,
            String state,
            int leaseEpoch,
            int attempt,
            Instant availableAt,
            @Nullable String holdReason,
            @Nullable Instant deadline,
            Instant createdAt,
            @Nullable Instant startedAt) {
        AgentRunFacts facts() {
            return new AgentRunFacts(
                    id,
                    AgentRunKind.valueOf(kind),
                    AgentRunBand.valueOf(band),
                    concurrencyKey,
                    AgentRunState.valueOf(state),
                    leaseEpoch,
                    attempt,
                    availableAt,
                    holdReason == null ? null : AgentRunHold.valueOf(holdReason),
                    deadline,
                    createdAt,
                    startedAt);
        }
    }

    @Query(
            value = FACTS + " WHERE id = :id AND workspace_id IS NOT DISTINCT FROM NULLIF(:workspaceId, 0)",
            nativeQuery = true)
    Optional<FactsRow> findFacts(@Param("id") UUID id, @Param("workspaceId") long workspaceId);

    @Query(value = FACTS + " WHERE workspace_id = :workspaceId AND id = ANY(CAST(:ids AS uuid[]))", nativeQuery = true)
    List<FactsRow> findAllFacts(@Param("workspaceId") long workspaceId, @Param("ids") UUID[] ids);

    /** The first runs by {@code available_at}, with every run that ties with the last of them. */
    @Query(value = FACTS + """
             WHERE workspace_id = :workspaceId AND id = ANY(CAST(:ids AS uuid[]))
             ORDER BY available_at FETCH FIRST :runs ROWS WITH TIES
            """, nativeQuery = true)
    List<FactsRow> findEarliestAvailable(
            @Param("workspaceId") long workspaceId, @Param("ids") UUID[] ids, @Param("runs") int runs);

    @Query(value = FACTS + """
             WHERE workspace_id = :workspaceId AND id = ANY(CAST(:ids AS uuid[])) AND available_at >= :since
             ORDER BY available_at DESC, id LIMIT :runs
            """, nativeQuery = true)
    List<FactsRow> findNewestAvailable(
            @Param("workspaceId") long workspaceId,
            @Param("ids") UUID[] ids,
            @Param("since") Instant since,
            @Param("runs") int runs);

    @Query(value = """
            SELECT COALESCE(array_agg(id), CAST('{}' AS uuid[])) AS ids FROM agent_run
             WHERE workspace_id = :workspaceId AND state = 'QUEUED' AND hold_reason = :#{#hold.name()}
            """, nativeQuery = true)
    HeldRuns findQueuedHeld(@Param("workspaceId") long workspaceId, @Param("hold") AgentRunHold hold);

    /** One array and not a row for each run: a workspace can hold all its queued runs at once. */
    interface HeldRuns {
        UUID[] getIds();
    }

    /** Whether the run waits on a hold, read from the row: a native requeue in this transaction is not in the cache. */
    @Query(value = """
            SELECT EXISTS (SELECT 1 FROM agent_run WHERE id = :id AND workspace_id IS NOT DISTINCT FROM NULLIF(:workspaceId, 0)
                             AND state = 'QUEUED' AND hold_reason IS NOT NULL)
            """, nativeQuery = true)
    boolean isHeld(@Param("id") UUID id, @Param("workspaceId") long workspaceId);

    @Modifying(flushAutomatically = true)
    @Query(
            "DELETE FROM AgentRun r WHERE r.id = :id AND (r.workspaceId = :workspaceId OR (r.workspaceId IS NULL AND :workspaceId = 0))"
                    + " AND r.state = de.tum.cit.aet.hephaestus.agentruns.run.AgentRunState.ENDED")
    int deleteEnded(@Param("id") UUID id, @Param("workspaceId") long workspaceId);

    @WorkspaceAgnostic("Retention deletes the ended runs of the domain rows it deleted, in every workspace")
    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM AgentRun r WHERE r.id IN :ids"
            + " AND r.state = de.tum.cit.aet.hephaestus.agentruns.run.AgentRunState.ENDED"
            + " AND r.holder = de.tum.cit.aet.hephaestus.agentruns.run.AgentRunHolder.SANDBOX")
    int deleteAllEndedById(@Param("ids") Collection<UUID> ids);

    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM AgentRun r WHERE r.workspaceId = :workspaceId AND r.id IN :ids")
    int deleteAllInWorkspace(@Param("workspaceId") long workspaceId, @Param("ids") Collection<UUID> ids);

    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM AgentRun r WHERE r.workspaceId = :workspaceId"
            + " AND r.holder = de.tum.cit.aet.hephaestus.agentruns.run.AgentRunHolder.SANDBOX")
    int deleteAllByWorkspaceId(@Param("workspaceId") long workspaceId);

    @WorkspaceAgnostic("Reads the database clock")
    @Query(value = "SELECT clock_timestamp()", nativeQuery = true)
    Instant databaseClock();

    @Query(value = """
        SELECT CAST(id AS text) AS id, state, CASE WHEN state = 'QUEUED'
            AND GREATEST(available_at, deferred_until) > transaction_timestamp()
            AND NOT\s""" + PAST_DEADLINE + """
            THEN GREATEST(available_at, deferred_until) END AS "futureDueAt"
          FROM agent_run r WHERE state IN ('QUEUED', 'LEASED')
           AND workspace_id IN (:workspaceIds)
        """, nativeQuery = true)
    List<EvaluationWork.Row> findEvaluationWork(
            @Param("workspaceIds") List<Long> workspaceIds, @Param("time") AgentRunTiming.Reading time);
}
