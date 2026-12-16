package de.tum.cit.aet.hephaestus.conversation;

import de.tum.cit.aet.hephaestus.core.WorkspaceAgnostic;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public interface ConversationTurnRepository extends JpaRepository<ConversationTurn, UUID> {

    Optional<ConversationTurn> findByIdAndWorkspaceId(UUID id, Long workspaceId);

    Optional<ConversationTurn> findByWorkspaceIdAndRequestId(Long workspaceId, String requestId);

    List<ConversationTurn> findByWorkspaceIdAndConversationIdAndStatus(
            Long workspaceId, UUID conversationId, ConversationTurn.Status status);

    /**
     * The turn's run is leased: a host holds the turn, running, or stopped while it commits its answer. The turn's run
     * ({@code agent_run}) holds the lease; the ledger only reads whether it is held.
     */
    String HELD_RUN = """
            (EXISTS (SELECT 1 FROM AgentRun held WHERE held.id = t.runId
                       AND held.state = de.tum.cit.aet.hephaestus.agent.run.AgentRunState.LEASED))
            """;

    interface TurnStatus {
        UUID getId();

        ConversationTurn.Status getStatus();
    }

    @Query(
            "SELECT t.id AS id, t.status AS status FROM ConversationTurn t WHERE t.workspaceId = :workspaceId AND t.id IN :ids")
    List<TurnStatus> findStatusesByWorkspaceIdAndIdIn(
            @Param("workspaceId") Long workspaceId, @Param("ids") Collection<UUID> ids);

    /** The queued and running turns of a main conversation and its threads, oldest first. */
    @Query("""
            SELECT t FROM ConversationTurn t JOIN Conversation c ON c.id = t.conversationId
            WHERE t.workspaceId = :workspaceId AND c.workspaceId = :workspaceId
              AND (c.id = :mainId OR c.parentConversationId = :mainId)
              AND t.status IN (de.tum.cit.aet.hephaestus.conversation.ConversationTurn.Status.QUEUED,
                               de.tum.cit.aet.hephaestus.conversation.ConversationTurn.Status.RUNNING)
            ORDER BY t.createdAt, t.id
            """)
    List<ConversationTurn> findActiveInTree(@Param("workspaceId") Long workspaceId, @Param("mainId") UUID mainId);

    @Query("""
            SELECT t FROM ConversationTurn t
            WHERE t.workspaceId = :workspaceId AND t.surface = :surface
              AND t.status IN (de.tum.cit.aet.hephaestus.conversation.ConversationTurn.Status.QUEUED,
                               de.tum.cit.aet.hephaestus.conversation.ConversationTurn.Status.RUNNING)
            ORDER BY t.id
            """)
    List<ConversationTurn> findActiveByWorkspaceIdAndSurface(
            @Param("workspaceId") Long workspaceId, @Param("surface") ConversationTurn.Surface surface);

    /**
     * The attempt's claim of the turn's run, live on the database clock: the run is leased under {@code epoch} and
     * its lease has not run out. Every fenced read of a turn credential joins it.
     */
    String LIVE_CLAIM = """
            JOIN agent_run r ON r.id = t.run_id AND r.workspace_id = t.workspace_id AND r.state = 'LEASED'
                             AND r.lease_epoch = :epoch AND r.leased_until > clock_timestamp()
            """;

    /** One database-clock read of the token's complete live attempt fence. */
    @Query(value = """
            SELECT EXISTS (
                SELECT 1 FROM conversation_turn t
            """ + LIVE_CLAIM + """
                WHERE t.id = :id AND t.workspace_id = :workspaceId AND t.attempt = :epoch AND t.run_id = :runId
                  AND t.status = 'RUNNING'
            )
            """, nativeQuery = true)
    boolean hasLiveLease(
            @Param("id") UUID id,
            @Param("workspaceId") long workspaceId,
            @Param("epoch") int epoch,
            @Param("runId") UUID runId);

    /** An attempt that holds its live lease, as any worker reads it for a call of its turn credential. */
    interface HeldAttempt {
        String getStatus();

        UUID getConversationId();

        Long getAccountId();

        @Nullable
        Instant getStartedAt();

        /** When the developer stopped the turn; {@code null} while it runs. */
        @Nullable
        Instant getFinishedAt();
    }

    /** A sandbox's attempt by its run: the turn the run drives, and when the run ends whatever its lease. */
    interface RunAttempt extends HeldAttempt {
        UUID getId();

        @Nullable
        Instant getDeadline();
    }

    /**
     * The attempt whose run lease is current on the database clock, with its stored work deadline.
     *
     * @return empty when the claim lost the run or its turn ended
     */
    @WorkspaceAgnostic("The sandbox's run names the workspace; the statement filters by it")
    @Query(value = """
            SELECT t.id AS id, t.status AS status, t.conversation_id AS conversationId, c.account_id AS accountId,
                   t.started_at AS startedAt, t.finished_at AS finishedAt, r.deadline AS deadline
              FROM conversation_turn t
              JOIN conversation c ON c.id = t.conversation_id AND c.workspace_id = t.workspace_id
            """ + LIVE_CLAIM + """
             WHERE t.workspace_id = :workspaceId AND t.run_id = :runId AND t.attempt = :epoch
               AND t.status IN ('RUNNING', 'STOPPED')
            """, nativeQuery = true)
    Optional<RunAttempt> findRunAttempt(
            @Param("workspaceId") long workspaceId, @Param("runId") UUID runId, @Param("epoch") int epoch);

    /**
     * Counts one load of the attempt's context folder, on the database clock, while the attempt holds its live lease
     * and has loaded fewer than {@code max} items.
     *
     * @return 1 when the load counts, 0 when the attempt reached {@code max} or lost its lease
     */
    @Modifying
    @Transactional
    @Query(value = """
            UPDATE conversation_turn t SET tools_loads = t.tools_loads + 1
             WHERE t.id = :id AND t.workspace_id = :workspaceId AND t.attempt = :epoch AND t.run_id = :runId
               AND t.status = 'RUNNING' AND t.tools_loads < :max
               AND EXISTS (SELECT 1 FROM agent_run r WHERE r.id = t.run_id AND r.workspace_id = t.workspace_id
                             AND r.state = 'LEASED' AND r.lease_epoch = :epoch AND r.leased_until > clock_timestamp())
            """, nativeQuery = true)
    int countToolsLoad(
            @Param("id") UUID id,
            @Param("workspaceId") long workspaceId,
            @Param("epoch") int epoch,
            @Param("runId") UUID runId,
            @Param("max") int max);

    /** Locks the row, so a state change reads the proxy's latest totals and the proxy waits for it. */
    @WorkspaceAgnostic("Locks by primary key; callers hold the id from a workspace-scoped read or a lease")
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT t FROM ConversationTurn t WHERE t.id = :id")
    Optional<ConversationTurn> lockById(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT t FROM ConversationTurn t WHERE t.id = :id AND t.workspaceId = :workspaceId")
    Optional<ConversationTurn> lockByIdAndWorkspaceId(@Param("id") UUID id, @Param("workspaceId") Long workspaceId);

    /** Locks the turn of a run, as the run's handler does before it moves the run. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT t FROM ConversationTurn t WHERE t.runId = :runId AND t.workspaceId = :workspaceId")
    Optional<ConversationTurn> lockByRun(@Param("runId") UUID runId, @Param("workspaceId") Long workspaceId);

    /**
     * Locks the turn of a run that a claim just leased, unless a stop holds it: the claim then rolls back, so the stop,
     * which locks the turn before the run, never waits for the claim's lock on the run.
     */
    @Query(
            value = "SELECT t.* FROM conversation_turn t WHERE t.run_id = :runId AND t.workspace_id = :workspaceId"
                    + " FOR UPDATE SKIP LOCKED",
            nativeQuery = true)
    Optional<ConversationTurn> lockClaimedByRun(@Param("runId") UUID runId, @Param("workspaceId") long workspaceId);

    interface ErasedTurnRow {
        UUID getId();

        long getWorkspaceId();
    }

    /** Queued digests redacted by a replica that did not end their runs. Lock the turns before the runs. */
    @Query(value = """
            SELECT t.id AS id, t.workspace_id AS "workspaceId" FROM conversation_turn t
            WHERE t.workspace_id IN (:workspaceIds)
              AND (CAST(:conversationId AS uuid) IS NULL OR t.conversation_id = :conversationId)
              AND t.status = 'QUEUED'
              AND EXISTS (SELECT 1 FROM conversation_entry e WHERE e.workspace_id = t.workspace_id
                            AND e.turn_id = t.id AND e.kind = 'DIGEST' AND e.redacted_at IS NOT NULL)
            ORDER BY t.id LIMIT :limit FOR UPDATE OF t SKIP LOCKED
            """, nativeQuery = true)
    List<ErasedTurnRow> lockErasedQueuedDigests(
            @Param("workspaceIds") Collection<Long> workspaceIds,
            @Param("conversationId") @Nullable UUID conversationId,
            @Param("limit") int limit);

    @Query("""
            SELECT COUNT(t) FROM ConversationTurn t
            WHERE t.workspaceId = :workspaceId AND t.conversationId = :conversationId
              AND t.status = de.tum.cit.aet.hephaestus.conversation.ConversationTurn.Status.QUEUED
            """)
    long countQueuedByWorkspaceIdAndConversationId(
            @Param("workspaceId") Long workspaceId, @Param("conversationId") UUID conversationId);

    /**
     * Locks queued turns and held turns, including stopped holders. A claim skips a locked row, so no turn of the conversation
     * starts while the caller holds them.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT t FROM ConversationTurn t
            WHERE t.workspaceId = :workspaceId AND t.conversationId = :conversationId
              AND (t.status IN (de.tum.cit.aet.hephaestus.conversation.ConversationTurn.Status.QUEUED,
                                de.tum.cit.aet.hephaestus.conversation.ConversationTurn.Status.RUNNING)
                   OR (t.status = de.tum.cit.aet.hephaestus.conversation.ConversationTurn.Status.STOPPED AND""" + HELD_RUN + """
                   ))
            ORDER BY t.id
            """)
    List<ConversationTurn> lockActiveByWorkspaceIdAndConversationId(
            @Param("workspaceId") Long workspaceId, @Param("conversationId") UUID conversationId);

    /**
     * The queued turns {@code t} that a worker may start: the head of its conversation's queue, in a conversation
     * where no host holds a turn. The queue of a conversation is in the order of its questions' {@code seq}, which a
     * submission takes under the conversation's lock. A claim and the reason a turn waits read this one rule.
     */
    String CLAIMABLE = """
            FROM conversation_turn t
            JOIN conversation_entry question ON question.turn_id = t.id AND question.kind = 'USER'
            WHERE t.status = 'QUEUED'
              AND NOT EXISTS (
                  SELECT 1 FROM conversation_turn earlier
                  JOIN conversation_entry asked ON asked.turn_id = earlier.id AND asked.kind = 'USER'
                  WHERE earlier.conversation_id = t.conversation_id AND earlier.status = 'QUEUED'
                    AND asked.seq < question.seq)
              AND NOT EXISTS (
                  SELECT 1 FROM conversation_turn held
                  JOIN agent_run held_run ON held_run.id = held.run_id AND held_run.state = 'LEASED'
                  WHERE held.conversation_id = t.conversation_id)
            """;

    /**
     * Of {@code ids}, the running turns of the workspace whose current attempt has a model call that the LLM proxy
     * admitted: the proxy opens a call's row ({@code llm_usage_event}) under the turn's run and the attempt's epoch only
     * after it admitted the call. Locks nothing.
     */
    @Query(value = """
                SELECT t.id FROM conversation_turn t
                WHERE t.workspace_id = :workspaceId AND t.id IN (:ids) AND t.status = 'RUNNING'
                  AND EXISTS (SELECT 1 FROM llm_usage_event e
                              WHERE e.run_id = t.run_id AND e.workspace_id = t.workspace_id
                                AND e.lease_epoch = t.attempt)
                """, nativeQuery = true)
    List<UUID> findWorkingIds(@Param("workspaceId") Long workspaceId, @Param("ids") Collection<UUID> ids);

    /** Of {@code ids}, the turns of the workspace that a worker may start now ({@link #CLAIMABLE}). Locks nothing. */
    @Query(
            value = "SELECT t.id " + CLAIMABLE + " AND t.workspace_id = :workspaceId AND t.id IN (:ids)",
            nativeQuery = true)
    List<UUID> findClaimableIds(@Param("workspaceId") Long workspaceId, @Param("ids") Collection<UUID> ids);

    /**
     * The turns that hold a Hephaestus slot now: those that run, and stopped ones whose host still commits their answer.
     * Every workspace counts, because every workspace shares the workers' Hephaestus slots.
     */
    @WorkspaceAgnostic("Every workspace shares the workers' Hephaestus slots")
    @Query("SELECT COUNT(t) FROM ConversationTurn t WHERE " + HELD_RUN)
    long countHeld();

    /** Whether a host holds the turn ({@link #HELD_RUN}). */
    @WorkspaceAgnostic("Reads one turn by its id, which the caller read in its workspace")
    @Query("SELECT COUNT(t) > 0 FROM ConversationTurn t WHERE t.id = :id AND " + HELD_RUN)
    boolean isHeld(@Param("id") UUID id);

    /** A queued turn, with what {@link ConversationLedgerEvents.TurnChanged} names. */
    interface QueuedTurn {
        Long getWorkspaceId();

        UUID getConversationId();

        Long getAccountId();

        UUID getId();

        String getSurface();

        int getAttempt();
    }

    /**
     * The newest {@code limit} turns that a worker may start ({@link #CLAIMABLE}), in every workspace. Locks nothing
     * and loads no entity.
     */
    @WorkspaceAgnostic(
            "Every workspace shares the workers' Hephaestus slots, so a change of them changes every workspace's waits")
    @Query(value = """
            SELECT t.workspace_id AS workspaceId, t.conversation_id AS conversationId, t.account_id AS accountId,
                   t.id AS id, t.surface AS surface, t.attempt AS attempt
            """ + CLAIMABLE + """
            ORDER BY t.created_at DESC, t.id DESC
            LIMIT :limit
            """, nativeQuery = true)
    List<QueuedTurn> findClaimable(@Param("limit") int limit);

    /**
     * The database clock at the start of the transaction. A turn's start takes it, because redactions and person
     * erasures stamp the same clock from other processes and are compared with the start.
     */
    @WorkspaceAgnostic("Reads the database clock")
    @Query(value = "SELECT now()", nativeQuery = true)
    Instant databaseNow();

    /** The database clock at this statement, not at the start of the transaction. */
    @WorkspaceAgnostic("Reads the database clock")
    @Query(value = "SELECT clock_timestamp()", nativeQuery = true)
    Instant databaseClock();

    @WorkspaceAgnostic("Fleet-wide queue depth for the conversation.turn.queued gauge")
    long countByStatusAndSurfaceNot(ConversationTurn.Status status, ConversationTurn.Surface surface);

    /**
     * Lets this transaction commit without waiting for its WAL flush. PostgreSQL serialises the commits of every
     * transaction that sent a notification, flush included, so with one flush per partial answer the database
     * commits only about one partial answer per flush interval across all turns. A partial answer is replaced by the
     * next one within 250 ms and by the end of its attempt, so a crash that loses the newest one loses nothing a
     * reader keeps.
     */
    @WorkspaceAgnostic("Sets one transaction-local setting and reads no table")
    @Query(value = "SELECT set_config('synchronous_commit', 'off', true)", nativeQuery = true)
    String commitWithoutFlushWait();

    /**
     * Locks every turn of an account in a workspace that can still store an answer, before the caller locks the tree's
     * main conversation: a turn's end locks its turn first ({@link ConversationTurnService#end}).
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT t FROM ConversationTurn t WHERE t.workspaceId = :workspaceId AND t.accountId = :accountId
              AND (t.status IN (de.tum.cit.aet.hephaestus.conversation.ConversationTurn.Status.QUEUED,
                                de.tum.cit.aet.hephaestus.conversation.ConversationTurn.Status.RUNNING)
                   OR (t.status = de.tum.cit.aet.hephaestus.conversation.ConversationTurn.Status.STOPPED AND
            """ + HELD_RUN + """
                   ))
            ORDER BY t.id
            """)
    List<ConversationTurn> lockActiveByWorkspaceIdAndAccountId(
            @Param("workspaceId") long workspaceId, @Param("accountId") long accountId);

    /**
     * The queued turns of an account that ask one of these entries. The ids are one array parameter: a whole
     * conversation has more entries than a statement takes parameters.
     */
    @Query(value = """
            SELECT t.id FROM conversation_turn t
            WHERE t.workspace_id = :workspaceId AND t.account_id = :accountId AND t.status = 'QUEUED'
              AND EXISTS (SELECT 1 FROM conversation_entry e
                          WHERE e.workspace_id = t.workspace_id AND e.turn_id = t.id
                            AND e.id = ANY(CAST(:entryIds AS uuid[])))
            """, nativeQuery = true)
    List<UUID> findQueuedAsking(
            @Param("workspaceId") long workspaceId,
            @Param("accountId") long accountId,
            @Param("entryIds") UUID[] entryIds);

    /** Running or stopped-but-held attempts can still settle an answer. Lock turns before cancelling their runs. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT t FROM ConversationTurn t WHERE t.workspaceId = :workspaceId AND t.accountId = :accountId
              AND (t.status = de.tum.cit.aet.hephaestus.conversation.ConversationTurn.Status.RUNNING
                   OR (t.status = de.tum.cit.aet.hephaestus.conversation.ConversationTurn.Status.STOPPED AND
            """ + HELD_RUN + """
                   )
                   OR (t.status = de.tum.cit.aet.hephaestus.conversation.ConversationTurn.Status.QUEUED
                       AND t.id IN :queuedIds))
            ORDER BY t.id
            """)
    List<ConversationTurn> lockForHistoryRemoval(
            @Param("workspaceId") long workspaceId,
            @Param("accountId") long accountId,
            @Param("queuedIds") List<UUID> queuedIds);

    /** Tests the frame against the current scope and attempt, including a normal stop's last partial. */
    @Query(value = """
            SELECT EXISTS (
                SELECT 1 FROM conversation_turn t
                JOIN conversation c ON c.workspace_id = t.workspace_id AND c.account_id = t.account_id
                                   AND c.parent_conversation_id IS NULL
                WHERE t.workspace_id = :workspaceId AND t.id = :id AND t.attempt = :epoch
                  AND t.status IN ('RUNNING', 'STOPPED')
                  AND t.account_id = :accountId AND t.conversation_id = :conversationId AND c.scope_epoch = :scopeEpoch
            )
            """, nativeQuery = true)
    boolean admitsFrame(
            @Param("workspaceId") long workspaceId,
            @Param("accountId") long accountId,
            @Param("conversationId") UUID conversationId,
            @Param("id") UUID id,
            @Param("epoch") int epoch,
            @Param("scopeEpoch") long scopeEpoch);

    /** A running attempt, as the read before its partial answer found it. */
    interface RunningAttempt {
        Instant getStartedAt();

        Long getWorkspaceId();

        UUID getConversationId();

        Long getAccountId();

        String getSurface();

        long getScopeEpoch();
    }

    /**
     * The running attempt that holds this live claim, read without a lock or a write: a partial answer only checks the
     * claim, because memory alone keeps it ({@link ConversationTurnProgress}).
     *
     * @return the attempt, or empty when the attempt no longer holds its live claim
     */
    @WorkspaceAgnostic("The worker holds the attempt's claim; the statement returns the turn's workspace")
    @Query(value = """
            SELECT t.workspace_id AS workspaceId, t.conversation_id AS conversationId, t.account_id AS accountId,
                   t.surface AS surface, t.started_at AS startedAt, c.scope_epoch AS scopeEpoch
              FROM conversation_turn t
              JOIN conversation c ON c.workspace_id = t.workspace_id AND c.account_id = t.account_id
                                 AND c.parent_conversation_id IS NULL
            """ + LIVE_CLAIM + """
             WHERE t.workspace_id = :workspaceId AND t.id = :id AND t.attempt = :epoch AND t.run_id = :runId
               AND t.status = 'RUNNING'
            """, nativeQuery = true)
    Optional<RunningAttempt> findRunningAttempt(
            @Param("workspaceId") long workspaceId,
            @Param("id") UUID id,
            @Param("epoch") int epoch,
            @Param("runId") UUID runId);

    /** The account a turn answers. */
    @Query("""
            SELECT c.accountId FROM ConversationTurn t JOIN Conversation c
              ON c.id = t.conversationId AND c.workspaceId = t.workspaceId
            WHERE t.id = :id AND t.workspaceId = :workspaceId
            """)
    Optional<Long> findAccountIdByIdAndWorkspaceId(@Param("id") UUID id, @Param("workspaceId") Long workspaceId);

    /** Queues a notification on {@code channel}, which PostgreSQL delivers when the transaction commits. */
    @WorkspaceAgnostic("Sends a notification and reads no table; the payload names its workspace")
    @Query(value = "SELECT 1 FROM (SELECT pg_notify(:channel, :payload)) sent", nativeQuery = true)
    int notifyLedger(@Param("channel") String channel, @Param("payload") String payload);
}
