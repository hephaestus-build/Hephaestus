package de.tum.cit.aet.hephaestus.context.sync;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import jakarta.persistence.QueryHint;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.hibernate.jpa.HibernateHints;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The {@code sync_job} rows as a queue that any server takes from. Every age uses the clock of the database. */
@Transactional(readOnly = true)
public interface SyncRunRepository extends Repository<SyncJob, Long> {

    /** A server beats once a minute, so three missed beats mean that it disappeared. */
    String SILENCE = "interval '3 minutes'";

    String LOST = "status = 'RUNNING' AND COALESCE(heartbeat_at, created_at) < now() - " + SILENCE;

    /** Somebody asked for a read of the whole connection. The schedule counts from the newest such job. */
    String FULL_REQUEST = "type <> 'BACKFILL' AND trigger_source <> 'SYSTEM'";

    interface Waiting {
        long getId();

        long getWorkspaceId();

        long getConnectionId();

        String getKind();

        /** How long no server has run the job. */
        long getWaitedSeconds();
    }

    @Transactional(readOnly = true)
    @WorkspaceAgnostic("Queue read across workspaces; the claim checks the workspace of each row")
    @Query(value = """
            SELECT id AS id, workspace_id AS "workspaceId", connection_id AS "connectionId", kind AS kind,
                waited_seconds AS "waitedSeconds"
            FROM public.waiting_sync_jobs(CAST(:kinds AS text[]))
            """, nativeQuery = true)
    List<Waiting> findWaiting(@Param("kinds") String[] kinds);

    interface Lost {
        long getId();

        long getWorkspaceId();
    }

    @Transactional(readOnly = true)
    @WorkspaceAgnostic("Only the job and workspace keys of the current organization")
    @Query(
            value = "SELECT id, workspace_id AS \"workspaceId\" FROM public.lost_sync_jobs(" + SILENCE + ")",
            nativeQuery = true)
    List<Lost> findLost();

    /**
     * Takes a job from a server that disappeared. {@code FOR UPDATE} conflicts with the share of an open page
     * ({@link #shareHold}), which a plain update would not. A job with an open page is left for the next minute.
     *
     * @return the id if this call took the job
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @Query(value = """
            WITH gone AS (SELECT id FROM sync_job WHERE workspace_id = :workspaceId AND id = :id AND
            """ + LOST + """
             FOR UPDATE SKIP LOCKED)
            UPDATE sync_job SET held_by = NULL, lost = lost + 1, heartbeat_at = now(),
                status = CASE WHEN cancel_requested THEN 'CANCELLED' WHEN lost + 1 >= 3 THEN 'FAILED' ELSE 'PENDING' END,
                finished_at = CASE WHEN cancel_requested OR lost + 1 >= 3 THEN now() END,
                error_summary = CASE WHEN NOT cancel_requested AND lost + 1 >= 3 THEN :reason END
            FROM gone WHERE sync_job.workspace_id = :workspaceId AND sync_job.id = gone.id
            RETURNING sync_job.id
            """, nativeQuery = true)
    Optional<Long> takeFromLostServer(
            @Param("id") long id, @Param("reason") String reason, @Param("workspaceId") long workspaceId);

    /** The holder puts its job back to wait. A job that an admin cancelled ends instead. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying(clearAutomatically = true)
    @Query(value = """
            UPDATE sync_job SET held_by = NULL, heartbeat_at = now(),
                status = CASE WHEN cancel_requested THEN 'CANCELLED' ELSE 'PENDING' END,
                finished_at = CASE WHEN cancel_requested THEN now() END
            WHERE workspace_id = :workspaceId AND id = :id AND held_by = :hold AND status = 'RUNNING'
            """, nativeQuery = true)
    int release(@Param("id") long id, @Param("hold") UUID hold, @Param("workspaceId") long workspaceId);

    /**
     * Shares the job until the page of this hold is stored. {@code FOR KEY SHARE} lets the heartbeat, the progress and a
     * cancel pass. The query does not flush: a caller can have changed a row that it must lock later.
     */
    @QueryHints(@QueryHint(name = HibernateHints.HINT_FLUSH_MODE, value = "COMMIT"))
    @Query(
            value =
                    "SELECT id FROM sync_job WHERE workspace_id = :workspaceId AND id = :id AND held_by = :hold AND status = 'RUNNING' FOR KEY SHARE",
            nativeQuery = true)
    Optional<Long> shareHold(@Param("id") long id, @Param("hold") UUID hold, @Param("workspaceId") long workspaceId);

    /** Remembers that a source was added, if a job runs now. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying(clearAutomatically = true)
    @Query("UPDATE SyncJob j SET j.again = true "
            + "WHERE j.workspaceId = :workspaceId AND j.connectionId = :connectionId AND j.status = RUNNING")
    int askAgain(@Param("workspaceId") long workspaceId, @Param("connectionId") long connectionId);

    @Transactional(readOnly = true)
    Optional<SyncJob> findFirstByWorkspaceIdAndConnectionIdOrderByCreatedAtDescIdDesc(
            long workspaceId, long connectionId);

    /** When somebody last asked for a read of the whole connection. */
    @Transactional(readOnly = true)
    @Query(
            value = "SELECT MAX(created_at) FROM sync_job WHERE workspace_id = :workspaceId "
                    + "AND connection_id = :connectionId AND " + FULL_REQUEST,
            nativeQuery = true)
    Optional<Instant> findLastFullRequest(
            @Param("workspaceId") long workspaceId, @Param("connectionId") long connectionId);

    @WorkspaceAgnostic("Reads the clock of the database and no table")
    @Query(value = "SELECT now()", nativeQuery = true)
    Instant databaseNow();
}
