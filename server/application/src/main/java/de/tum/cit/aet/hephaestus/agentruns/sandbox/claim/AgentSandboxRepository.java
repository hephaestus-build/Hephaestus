package de.tum.cit.aet.hephaestus.agentruns.sandbox.claim;

import de.tum.cit.aet.hephaestus.platform.persistence.MaintenanceBarrier;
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

/**
 * Every write of a sandbox is one conditional statement on the database clock, so two server replicas that act on the
 * same row change it once. A sandbox is live while it is {@code REQUESTED} or {@code READY}, and a subject has at most
 * one live sandbox ({@code uq_agent_sandbox_live_subject}).
 */
interface AgentSandboxRepository extends JpaRepository<AgentSandbox, UUID> {

    /** A sandbox as the owner and the reaper read it. */
    interface SandboxRow {
        UUID getId();

        long getWorkspaceId();

        String getSubjectKey();

        String getKind();

        String getClaimName();

        String getState();

        Instant getShutdownAt();
    }

    interface BoundSandboxRow extends SandboxRow {
        @Nullable
        String getAddress();
    }

    /** How long a sandbox that just leased a run is safe from the held rule. */
    int HELD_GRACE_SECONDS = 10;

    /**
     * The subject of sandbox {@code x} has a run whose hold is in force, and no other open run. A held run waits for its
     * cause to be lifted or for its hold to run out, not for this sandbox. A hold that ran out leaves {@code
     * hold_reason} set until a claim clears it, so only {@code available_at} tells whether it is still in force.
     *
     * <p>The sandbox must also have leased nothing for {@link #HELD_GRACE_SECONDS}. The reaper's row lock re-checks
     * only the sandbox's own row against a lease that commits during its statement, and a lease sets {@code
     * last_used_at}; the runs in this subquery keep the statement's older snapshot.
     */
    String HELD = """
            SELECT 1 FROM agent_run h
             WHERE (h.workspace_id = x.workspace_id OR (h.workspace_id IS NULL AND x.workspace_id IS NULL)) AND h.concurrency_key = x.subject_key
               AND h.state = 'QUEUED' AND h.hold_reason IS NOT NULL AND h.available_at > clock_timestamp()
               AND x.last_used_at <= clock_timestamp() - make_interval(secs =>""" + HELD_GRACE_SECONDS + """
            )
               AND NOT EXISTS (SELECT 1 FROM agent_run o
                                WHERE (o.workspace_id = x.workspace_id OR (o.workspace_id IS NULL AND x.workspace_id IS NULL)) AND o.concurrency_key = x.subject_key
                                  AND o.state <> 'ENDED'
                                  AND NOT (o.state = 'QUEUED' AND o.hold_reason IS NOT NULL
                                           AND o.available_at > clock_timestamp()))
            """;

    /** A sandbox that the reaper took back, and why. */
    interface RetiredRow extends SandboxRow {
        /** {@code expired}, {@code start_limit}, {@code held} or {@code idle}. */
        String getReason();
    }

    /** Spaces on both ends: a text block drops the trailing space of the {@code RETURNING} before it. */
    String COLUMNS = " id, COALESCE(workspace_id, 0) AS \"workspaceId\", subject_key AS \"subjectKey\", kind,"
            + " claim_name AS \"claimName\", state, shutdown_at AS \"shutdownAt\" ";

    /** Takes the maintenance barrier for the transaction; false while a migration runs or waits. Reads no table. */
    @WorkspaceAgnostic("Reads a database-wide advisory lock and no table")
    @Query(value = "SELECT " + MaintenanceBarrier.LIFTED, nativeQuery = true)
    boolean maintenanceBarrierLifted();

    /** Ends a blocked claim transaction before the sandbox's request times out. The setting is local to this transaction. */
    @WorkspaceAgnostic("Sets a transaction timeout and reads no table")
    @Query(value = "SELECT set_config('transaction_timeout', CAST(:millis AS text), true)", nativeQuery = true)
    String limitClaimTransaction(@Param("millis") long millis);

    /** Requests the subject's sandbox; empty when the subject already has a live one. */
    @Query(value = """
            INSERT INTO agent_sandbox (id, workspace_id, subject_key, kind, claim_name, shutdown_at)
            VALUES (:id, NULLIF(:workspaceId, 0), :subjectKey, :kind, :claimName, :shutdownAt)
            ON CONFLICT (workspace_id, subject_key) WHERE state IN ('REQUESTED', 'READY') DO NOTHING
            RETURNING""" + COLUMNS, nativeQuery = true)
    Optional<SandboxRow> request(
            @Param("id") UUID id,
            @Param("workspaceId") long workspaceId,
            @Param("subjectKey") String subjectKey,
            @Param("kind") String kind,
            @Param("claimName") String claimName,
            @Param("shutdownAt") Instant shutdownAt);

    /** Physical capacity of a kind, including copies whose deletion must finish before their slot is free. */
    @WorkspaceAgnostic("The dispatch counts the live sandboxes of every workspace against one limit")
    @Query(value = """
            SELECT count(*) FROM agent_sandbox WHERE kind = :kind AND state IN ('REQUESTED', 'READY', 'DELETING')
            """, nativeQuery = true)
    int countLive(@Param("kind") String kind);

    /** Retires the oldest warm conversation copy under pressure, never a subject with queued or leased work. */
    @WorkspaceAgnostic("Dispatch reclaims idle conversation capacity across workspaces; each row carries its workspace")
    @Query(value = """
            WITH picked AS (
              SELECT s.id FROM agent_sandbox s
               WHERE s.kind = 'CONVERSATION' AND s.state = 'READY'
                 AND NOT EXISTS (SELECT 1 FROM agent_run r
                                  WHERE (r.workspace_id = s.workspace_id OR (r.workspace_id IS NULL AND s.workspace_id IS NULL)) AND r.concurrency_key = s.subject_key
                                    AND r.state <> 'ENDED')
               ORDER BY s.last_used_at, s.created_at, s.id
               LIMIT 1 FOR UPDATE OF s SKIP LOCKED)
            UPDATE agent_sandbox s SET state = 'DELETING' FROM picked WHERE s.id = picked.id
            RETURNING s.id, COALESCE(s.workspace_id, 0) AS "workspaceId", s.subject_key AS "subjectKey", s.kind,
                      s.claim_name AS "claimName", s.state, s.shutdown_at AS "shutdownAt"
            """, nativeQuery = true)
    Optional<SandboxRow> retireIdleConversation();

    @Query(value = "SELECT" + COLUMNS + """
             FROM agent_sandbox WHERE (workspace_id = :workspaceId OR (workspace_id IS NULL AND :workspaceId = 0)) AND subject_key = :subjectKey
              AND state IN ('REQUESTED', 'READY')
            """, nativeQuery = true)
    Optional<SandboxRow> findLive(@Param("workspaceId") long workspaceId, @Param("subjectKey") String subjectKey);

    /** A subject that has a live sandbox. */
    interface LiveSubject {
        long getWorkspaceId();

        String getSubjectKey();
    }

    @WorkspaceAgnostic("The dispatch reads a page of due runs of every workspace; each row carries its workspace")
    @Query(value = """
            SELECT COALESCE(workspace_id, 0) AS "workspaceId", subject_key AS "subjectKey" FROM agent_sandbox
             WHERE subject_key IN (:subjectKeys) AND state IN ('REQUESTED', 'READY')
            """, nativeQuery = true)
    List<LiveSubject> findLiveSubjects(@Param("subjectKeys") Collection<String> subjectKeys);

    /** A sandbox's first gateway call sets its address and makes it {@code READY}. */
    @Query(value = """
            UPDATE agent_sandbox SET state = 'READY', address = :address, last_used_at = clock_timestamp()
             WHERE id = :id AND (workspace_id = :workspaceId OR (workspace_id IS NULL AND :workspaceId = 0)) AND subject_key = :subjectKey
               AND state = 'REQUESTED' AND shutdown_at > clock_timestamp()
            RETURNING""" + COLUMNS, nativeQuery = true)
    Optional<SandboxRow> markReady(
            @Param("id") UUID id,
            @Param("workspaceId") long workspaceId,
            @Param("subjectKey") String subjectKey,
            @Param("address") String address);

    String READY_ROW = """
             FROM agent_sandbox WHERE id = :id AND (workspace_id = :workspaceId OR (workspace_id IS NULL AND :workspaceId = 0)) AND subject_key = :subjectKey
              AND state = 'READY' AND shutdown_at > clock_timestamp()
            """;

    /** A read from the bound address. A call that leases nothing is no use of the sandbox. */
    @Query(value = "SELECT" + COLUMNS + READY_ROW + " AND address = :address", nativeQuery = true)
    Optional<SandboxRow> findReady(
            @Param("id") UUID id,
            @Param("workspaceId") long workspaceId,
            @Param("subjectKey") String subjectKey,
            @Param("address") String address);

    /**
     * Locks the live sandbox while the caller takes it back for an address mismatch. A sandbox that a server of the
     * previous release made {@code READY} has no address, and it is taken back too.
     */
    @Query(
            value = "SELECT" + COLUMNS + ", address " + READY_ROW
                    + " AND address IS DISTINCT FROM :address FOR NO KEY UPDATE",
            nativeQuery = true)
    Optional<BoundSandboxRow> lockReadyFromAnotherAddress(
            @Param("id") UUID id,
            @Param("workspaceId") long workspaceId,
            @Param("subjectKey") String subjectKey,
            @Param("address") String address);

    /**
     * Holds a live sandbox until the caller's transaction ends, so no reaper or release takes it back meanwhile; the
     * reaper skips a row that this holds.
     */
    String LIVE_ROW = "SELECT" + COLUMNS + """
             FROM agent_sandbox WHERE id = :id AND (workspace_id = :workspaceId OR (workspace_id IS NULL AND :workspaceId = 0)) AND subject_key = :subjectKey
              AND state IN ('REQUESTED', 'READY') AND shutdown_at > clock_timestamp()
            """;

    @Query(value = LIVE_ROW + " FOR SHARE", nativeQuery = true)
    Optional<SandboxRow> lockLive(
            @Param("id") UUID id, @Param("workspaceId") long workspaceId, @Param("subjectKey") String subjectKey);

    /**
     * Holds a live sandbox as {@link #lockLive} does, to mark it ({@link #markCarriesSource}). Two handoffs that shared
     * the row and then updated it would deadlock, so this one takes the row exclusively from the start.
     */
    @Query(value = LIVE_ROW + " FOR NO KEY UPDATE", nativeQuery = true)
    Optional<SandboxRow> lockLiveToMark(
            @Param("id") UUID id, @Param("workspaceId") long workspaceId, @Param("subjectKey") String subjectKey);

    /** Marks a sandbox that received context or repository content; the caller holds it ({@link #lockLiveToMark}). */
    @Modifying(flushAutomatically = true)
    @Query(value = """
            UPDATE agent_sandbox SET carries_source = true
             WHERE id = :id AND (workspace_id = :workspaceId OR (workspace_id IS NULL AND :workspaceId = 0)) AND NOT carries_source
            """, nativeQuery = true)
    int markCarriesSource(@Param("id") UUID id, @Param("workspaceId") long workspaceId);

    /** Whether another sandbox of the subject is still being deleted. */
    @Query(value = """
            SELECT EXISTS (SELECT 1 FROM agent_sandbox
             WHERE (workspace_id = :workspaceId OR (workspace_id IS NULL AND :workspaceId = 0)) AND subject_key = :subjectKey
               AND state = 'DELETING' AND id <> :id)
            """, nativeQuery = true)
    boolean otherDeleting(
            @Param("id") UUID id, @Param("workspaceId") long workspaceId, @Param("subjectKey") String subjectKey);

    /** Whether the sandbox received context or repository content ({@link #markCarriesSource}). */
    @Query(value = """
            SELECT carries_source FROM agent_sandbox
             WHERE id = :id AND (workspace_id = :workspaceId OR (workspace_id IS NULL AND :workspaceId = 0))
            """, nativeQuery = true)
    boolean carriesSource(@Param("id") UUID id, @Param("workspaceId") long workspaceId);

    /** One pull holds the physical sandbox exclusively, so competing run claims never wait on each other under shared locks. */
    @Query(value = LIVE_ROW + " FOR UPDATE SKIP LOCKED", nativeQuery = true)
    Optional<SandboxRow> tryLockForClaim(
            @Param("id") UUID id, @Param("workspaceId") long workspaceId, @Param("subjectKey") String subjectKey);

    /** The first claim of a run is cold only when this physical sandbox served no earlier claim. */
    interface RunStart {
        Instant getStartedAt();

        boolean getCold();
    }

    @Query(value = """
            SELECT r.started_at AS "startedAt", NOT EXISTS (
                     SELECT 1 FROM agent_run previous
                      WHERE (previous.workspace_id = s.workspace_id OR (previous.workspace_id IS NULL AND s.workspace_id IS NULL)) AND previous.concurrency_key = s.subject_key
                        AND previous.started_at >= s.created_at
                        AND (previous.id <> r.id OR r.lease_epoch > 1)) AS cold
              FROM agent_sandbox s
              JOIN agent_run r ON (r.workspace_id = s.workspace_id OR (r.workspace_id IS NULL AND s.workspace_id IS NULL)) AND r.concurrency_key = s.subject_key
             WHERE s.id = :sandboxId AND (s.workspace_id = :workspaceId OR (s.workspace_id IS NULL AND :workspaceId = 0)) AND s.subject_key = :subjectKey
               AND r.id = :runId AND r.lease_epoch = :epoch AND r.started_at IS NOT NULL
            """, nativeQuery = true)
    Optional<RunStart> findRunStart(
            @Param("sandboxId") UUID sandboxId,
            @Param("workspaceId") long workspaceId,
            @Param("subjectKey") String subjectKey,
            @Param("runId") UUID runId,
            @Param("epoch") int epoch);

    /** The sandbox leased a run of its subject: the idle limits count from now. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE agent_sandbox SET last_used_at = clock_timestamp()
             WHERE id = :id AND (workspace_id = :workspaceId OR (workspace_id IS NULL AND :workspaceId = 0)) AND state IN ('REQUESTED', 'READY')
            """, nativeQuery = true)
    int used(@Param("id") UUID id, @Param("workspaceId") long workspaceId);

    /** Takes back this one sandbox, if it is still live; a newer sandbox of its subject stays. */
    @Query(value = """
            UPDATE agent_sandbox SET state = 'DELETING'
             WHERE id = :id AND (workspace_id = :workspaceId OR (workspace_id IS NULL AND :workspaceId = 0)) AND state IN ('REQUESTED', 'READY')
            RETURNING""" + COLUMNS, nativeQuery = true)
    Optional<SandboxRow> releaseSandbox(@Param("id") UUID id, @Param("workspaceId") long workspaceId);

    /** Reads the specific revoked sandbox so its claim can be removed after the revocation commits. */
    @Query(value = "SELECT" + COLUMNS + """
            FROM agent_sandbox WHERE id = :id AND workspace_id IS NOT DISTINCT FROM NULLIF(:workspaceId, 0)
              AND state = 'DELETING'
            """, nativeQuery = true)
    Optional<SandboxRow> findDeleting(@Param("id") UUID id, @Param("workspaceId") long workspaceId);

    /** Takes back this physical sandbox, including a deletion that must be retried. */
    @Query(value = """
            UPDATE agent_sandbox SET state = 'DELETING'
             WHERE id = :id AND (workspace_id = :workspaceId OR (workspace_id IS NULL AND :workspaceId = 0)) AND state IN ('REQUESTED', 'READY', 'DELETING')
            RETURNING""" + COLUMNS, nativeQuery = true)
    Optional<SandboxRow> releaseCopy(@Param("id") UUID id, @Param("workspaceId") long workspaceId);

    /** Takes back the subject's live sandbox, as an erasure or a change of access does. */
    @Query(value = """
            UPDATE agent_sandbox SET state = 'DELETING'
             WHERE (workspace_id = :workspaceId OR (workspace_id IS NULL AND :workspaceId = 0)) AND subject_key = :subjectKey AND state IN ('REQUESTED', 'READY')
            RETURNING""" + COLUMNS, nativeQuery = true)
    Optional<SandboxRow> release(@Param("workspaceId") long workspaceId, @Param("subjectKey") String subjectKey);

    /** Physical conversation copies still owned by a selected workspace, including failed deletions. */
    @Query(
            value = "SELECT" + COLUMNS + " FROM agent_sandbox WHERE workspace_id = :workspaceId"
                    + " AND kind = 'CONVERSATION' AND state IN ('REQUESTED', 'READY', 'DELETING') ORDER BY id",
            nativeQuery = true)
    List<SandboxRow> findConversationCopies(@Param("workspaceId") long workspaceId);

    /** Retires warm and active sandbox copies of the owner's conversation tree. */
    @Modifying
    @Query(value = """
            UPDATE agent_sandbox s SET state = 'DELETING'
             WHERE s.workspace_id = :workspaceId AND s.kind = 'CONVERSATION' AND s.state IN ('REQUESTED', 'READY')
               AND s.subject_key = ANY(CAST(:subjects AS text[]))
            """, nativeQuery = true)
    int revokeConversationTree(@Param("workspaceId") long workspaceId, @Param("subjects") String[] subjects);

    /** Revokes conversation credentials in the transaction that changes access. The reaper deletes claims. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE agent_sandbox SET state = 'DELETING'
             WHERE (workspace_id = :workspaceId OR (workspace_id IS NULL AND :workspaceId = 0)) AND kind = 'CONVERSATION' AND state IN ('REQUESTED', 'READY')
            """, nativeQuery = true)
    int revokeConversations(@Param("workspaceId") long workspaceId);

    /** Whether a conversation sandbox of the run's subject is still live: a revocation has not taken it back. */
    @Query(value = """
            SELECT EXISTS (
                SELECT 1 FROM agent_run r
                JOIN agent_sandbox s ON s.workspace_id = r.workspace_id AND s.subject_key = r.concurrency_key
                                    AND s.kind = 'CONVERSATION' AND s.state IN ('REQUESTED', 'READY')
                WHERE r.id = :runId AND r.workspace_id = :workspaceId
            )
            """, nativeQuery = true)
    boolean servesRunLive(@Param("workspaceId") long workspaceId, @Param("runId") UUID runId);

    /**
     * The reaper's one rule. A live sandbox is taken back when its shutdown time passed, when it did not call the
     * gateway within the start limit, or when its subject has no queued or leased run and it leased no run for its
     * kind's idle limit. A review sandbox is taken back at once when every open run of its subject is held: a hold
     * lasts until its cause is lifted, and the run gets a new sandbox when it is due again. A sandbox that another
     * replica takes back at the same moment is skipped.
     */
    @WorkspaceAgnostic("The reaper takes back sandboxes of every workspace; each row carries its workspace")
    @Query(value = """
            WITH picked AS (
              SELECT x.id,
                     CASE WHEN x.shutdown_at <= clock_timestamp() THEN 'expired'
                          WHEN x.state = 'REQUESTED'
                               AND x.created_at <= clock_timestamp() - make_interval(secs => :startSeconds)
                            THEN 'start_limit'
                          WHEN x.kind <> 'CONVERSATION' AND EXISTS (""" + HELD + """
                          ) THEN 'held'
                          ELSE 'idle' END AS reason
                FROM agent_sandbox x
               WHERE x.state IN ('REQUESTED', 'READY')
                 AND (x.shutdown_at <= clock_timestamp()
                      OR (x.state = 'REQUESTED'
                          AND x.created_at <= clock_timestamp() - make_interval(secs => :startSeconds))
                      OR (x.last_used_at <= clock_timestamp() - make_interval(secs =>
                              CASE WHEN x.kind = 'CONVERSATION' THEN :conversationIdleSeconds ELSE :idleSeconds END)
                          AND NOT EXISTS (SELECT 1 FROM agent_run r
                                           WHERE (r.workspace_id = x.workspace_id OR (r.workspace_id IS NULL AND x.workspace_id IS NULL))
                                             AND r.concurrency_key = x.subject_key AND r.state <> 'ENDED'))
                      OR (x.kind <> 'CONVERSATION' AND EXISTS (""" + HELD + """
                          )))
               LIMIT :batch FOR UPDATE OF x SKIP LOCKED)
            UPDATE agent_sandbox s SET state = 'DELETING' FROM picked WHERE s.id = picked.id
            RETURNING s.id, COALESCE(s.workspace_id, 0) AS "workspaceId", s.subject_key AS "subjectKey", s.kind,
                      s.claim_name AS "claimName", s.state, s.shutdown_at AS "shutdownAt", picked.reason
            """, nativeQuery = true)
    List<RetiredRow> retire(
            @Param("startSeconds") long startSeconds,
            @Param("idleSeconds") long idleSeconds,
            @Param("conversationIdleSeconds") long conversationIdleSeconds,
            @Param("batch") int batch);

    /**
     * The sandboxes of every workspace, in every state; the sandbox capacity bounds them. A ready sandbox called the
     * gateway, so its claim existed then.
     */
    @WorkspaceAgnostic("The reaper compares the sandboxes of every workspace with the claims of the namespace")
    @Query(value = "SELECT" + COLUMNS + "FROM agent_sandbox ORDER BY id", nativeQuery = true)
    List<SandboxRow> findRows();

    /** Takes back a ready sandbox whose claim is gone, if it is still ready with that claim. */
    @Query(value = """
            UPDATE agent_sandbox SET state = 'DELETING'
             WHERE id = :id AND (workspace_id = :workspaceId OR (workspace_id IS NULL AND :workspaceId = 0)) AND claim_name = :claimName AND state = 'READY'
            RETURNING""" + COLUMNS, nativeQuery = true)
    Optional<SandboxRow> takeBackLost(
            @Param("id") UUID id, @Param("workspaceId") long workspaceId, @Param("claimName") String claimName);

    /**
     * Takes back the live sandboxes of these finished claims, in either live state. A claim name belongs to one sandbox,
     * so a newer sandbox of the same subject, with its own claim, stays. A row that another replica holds or takes back
     * at the same moment is skipped.
     */
    @WorkspaceAgnostic("The reaper compares the claims of the namespace with the rows of every workspace")
    @Query(value = """
            WITH picked AS (
              SELECT id FROM agent_sandbox
               WHERE claim_name IN (:claimNames) AND state IN ('REQUESTED', 'READY')
               LIMIT :batch FOR UPDATE SKIP LOCKED)
            UPDATE agent_sandbox s SET state = 'DELETING' FROM picked
             WHERE s.id = picked.id AND s.state IN ('REQUESTED', 'READY')
            RETURNING s.id, COALESCE(s.workspace_id, 0) AS "workspaceId", s.subject_key AS "subjectKey", s.kind,
                      s.claim_name AS "claimName", s.state, s.shutdown_at AS "shutdownAt"
            """, nativeQuery = true)
    List<SandboxRow> takeBackFinished(@Param("claimNames") Collection<String> claimNames, @Param("batch") int batch);

    /** The sandboxes whose claims are being deleted, oldest first, including the ones whose earlier delete failed. */
    @WorkspaceAgnostic("The reaper deletes the claims of every workspace; each row carries its workspace")
    @Query(value = "SELECT" + COLUMNS + """
             FROM agent_sandbox WHERE state = 'DELETING' ORDER BY created_at, id LIMIT :batch
            """, nativeQuery = true)
    List<SandboxRow> findDeleting(@Param("batch") int batch);

    /** Deletes a sandbox whose claim is gone. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            DELETE FROM agent_sandbox WHERE id = :id AND (workspace_id = :workspaceId OR (workspace_id IS NULL AND :workspaceId = 0)) AND state = 'DELETING'
            """, nativeQuery = true)
    int deleteGone(@Param("id") UUID id, @Param("workspaceId") long workspaceId);

    /**
     * The latest run that the sandbox can have served: a run of its subject that started while the sandbox lived, up to
     * its last lease. A newer sandbox of the subject leases later, so its runs are not named.
     */
    @Query(value = """
            SELECT r.id FROM agent_sandbox s
              JOIN agent_run r ON (r.workspace_id = s.workspace_id OR (r.workspace_id IS NULL AND s.workspace_id IS NULL)) AND r.concurrency_key = s.subject_key
             WHERE s.id = :sandboxId AND (s.workspace_id = :workspaceId OR (s.workspace_id IS NULL AND :workspaceId = 0))
               AND r.started_at BETWEEN s.created_at AND s.last_used_at
             ORDER BY r.started_at DESC LIMIT 1
            """, nativeQuery = true)
    Optional<UUID> findServedRunId(@Param("sandboxId") UUID sandboxId, @Param("workspaceId") long workspaceId);

    /** Which of these claims a sandbox row names, in any state. */
    @WorkspaceAgnostic("The reaper compares every claim of the sandbox namespace with the rows of every workspace")
    @Query(value = "SELECT claim_name FROM agent_sandbox WHERE claim_name IN (:names)", nativeQuery = true)
    List<String> findClaimNames(@Param("names") Collection<String> names);

    /** Deletes the workspace's sandboxes. Their claims then have no row, and the reaper deletes them. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = "DELETE FROM agent_sandbox WHERE workspace_id = :workspaceId", nativeQuery = true)
    int deleteAllByWorkspaceId(@Param("workspaceId") long workspaceId);
}
