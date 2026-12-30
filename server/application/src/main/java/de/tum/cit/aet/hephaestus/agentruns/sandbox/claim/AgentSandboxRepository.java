package de.tum.cit.aet.hephaestus.agentruns.sandbox.claim;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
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

    /** Spaces on both ends: a text block drops the trailing space of the {@code RETURNING} before it. */
    String COLUMNS = " id, COALESCE(workspace_id, 0) AS \"workspaceId\", subject_key AS \"subjectKey\", kind,"
            + " claim_name AS \"claimName\", state, shutdown_at AS \"shutdownAt\" ";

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

    /** Physical conversation copies still owned by a selected workspace, including failed deletions. */
    @Query(
            value = "SELECT" + COLUMNS + " FROM agent_sandbox WHERE workspace_id = :workspaceId"
                    + " AND kind = 'CONVERSATION' AND state IN ('REQUESTED', 'READY', 'DELETING') ORDER BY id",
            nativeQuery = true)
    List<SandboxRow> findConversationCopies(@Param("workspaceId") long workspaceId);

    /** Revoked sandboxes, oldest first, including the ones whose earlier delete failed. */
    @WorkspaceAgnostic("The reaper deletes revoked rows in every workspace; each row carries its workspace")
    @Query(value = "SELECT" + COLUMNS + """
             FROM agent_sandbox WHERE state = 'DELETING' ORDER BY created_at, id LIMIT :batch
            """, nativeQuery = true)
    List<SandboxRow> findDeleting(@Param("batch") int batch);

    /** Deletes a revoked sandbox row. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            DELETE FROM agent_sandbox WHERE id = :id AND (workspace_id = :workspaceId OR (workspace_id IS NULL AND :workspaceId = 0)) AND state = 'DELETING'
            """, nativeQuery = true)
    int deleteGone(@Param("id") UUID id, @Param("workspaceId") long workspaceId);

    /** Deletes the workspace's sandboxes. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = "DELETE FROM agent_sandbox WHERE workspace_id = :workspaceId", nativeQuery = true)
    int deleteAllByWorkspaceId(@Param("workspaceId") long workspaceId);
}
