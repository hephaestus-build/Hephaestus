package de.tum.cit.aet.hephaestus.agentruns.run;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Every write of a run is a conditional update on the database clock. */
interface AgentRunRepository extends JpaRepository<AgentRun, UUID> {

    /** How the end of a run settles a call it left open. */
    String SETTLE = """
            UPDATE llm_usage_event
               SET call_state = 'SETTLED', measurement_verification = 'UNVERIFIABLE', pricing_state = 'UNPRICED',
                   cost_usd = NULL, unreported_calls = 1
            """;

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE agent_run SET state = 'ENDED', leased_until = NULL, hold_reason = NULL, deferred_until = NULL, stop_reason = 'CANCELLED',
                   reap_failures = 0, reap_failed_at = NULL, reap_retry_at = NULL,
                   ended_at = clock_timestamp()
             WHERE id = :runId AND workspace_id IS NOT DISTINCT FROM NULLIF(:workspaceId, 0) AND state <> 'ENDED'
            """, nativeQuery = true)
    int cancel(@Param("runId") UUID runId, @Param("workspaceId") long workspaceId);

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

    /**
     * Settles the model calls that ended runs left open: each ends unverifiable and unpriced, never at zero cost. The
     * caller writes the runs' end in the same transaction. A call that returns later measures its row again ({@code
     * LlmUsageRecorder#complete}).
     */
    @Modifying(flushAutomatically = true)
    @Query(value = SETTLE + """
             WHERE run_id IN (:runIds) AND workspace_id IS NOT DISTINCT FROM NULLIF(:workspaceId, 0) AND call_state = 'OPEN'
            """, nativeQuery = true)
    int settleCancelledCalls(@Param("runIds") Collection<UUID> runIds, @Param("workspaceId") long workspaceId);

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

    @Query(value = FACTS + " WHERE workspace_id = :workspaceId AND id = ANY(CAST(:ids AS uuid[]))", nativeQuery = true)
    List<FactsRow> findAllFacts(@Param("workspaceId") long workspaceId, @Param("ids") UUID[] ids);

    /** The first runs by {@code available_at}, with every run that ties with the last of them. */
    @Query(value = FACTS + """
             WHERE workspace_id = :workspaceId AND id = ANY(CAST(:ids AS uuid[]))
             ORDER BY available_at FETCH FIRST :runs ROWS WITH TIES
            """, nativeQuery = true)
    List<FactsRow> findEarliestAvailable(
            @Param("workspaceId") long workspaceId, @Param("ids") UUID[] ids, @Param("runs") int runs);

    @Query(value = """
            SELECT COALESCE(array_agg(id), CAST('{}' AS uuid[])) AS ids FROM agent_run
             WHERE workspace_id = :workspaceId AND state = 'QUEUED' AND hold_reason = :#{#hold.name()}
            """, nativeQuery = true)
    HeldRuns findQueuedHeld(@Param("workspaceId") long workspaceId, @Param("hold") AgentRunHold hold);

    /** One array and not a row for each run: a workspace can hold all its queued runs at once. */
    interface HeldRuns {
        UUID[] getIds();
    }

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
    @Query("DELETE FROM AgentRun r WHERE r.workspaceId = :workspaceId")
    int deleteAllByWorkspaceId(@Param("workspaceId") long workspaceId);

    /**
     * Holds the lease against every concurrent cancel or end until the caller's transaction ends: an update of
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

    /** Moves an open run's deadline to {@code by} unless it is earlier already ({@link AgentRuns#endBy}). */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE agent_run SET deadline = LEAST(COALESCE(deadline, :by), :by)
             WHERE id = :runId AND workspace_id IS NOT DISTINCT FROM NULLIF(:workspaceId, 0) AND state <> 'ENDED'
            """, nativeQuery = true)
    int endBy(@Param("runId") UUID runId, @Param("workspaceId") long workspaceId, @Param("by") Instant by);

    @WorkspaceAgnostic("Reads the database clock")
    @Query(value = "SELECT clock_timestamp()", nativeQuery = true)
    Instant databaseClock();
}
