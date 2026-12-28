package de.tum.cit.aet.hephaestus.work.sync;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.platform.persistence.MaintenanceBarrier;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface SyncJobRepository extends JpaRepository<SyncJob, Long> {

    /**
     * A PENDING job that no runner claimed within two minutes: its runner did not start it, as when its claim and its
     * outcome could not be written and its replica then stopped. The slot frees then, not at the heartbeat expiry.
     */
    String UNCLAIMED = "OR (status = 'PENDING' AND created_at < now() - interval '2 minutes')";

    Optional<SyncJob> findByIdAndWorkspaceId(Long id, long workspaceId);

    /** Job history page. Callers supply the sort (see {@code SyncStatusService}, {@code createdAt} desc). */
    Page<SyncJob> findByConnectionIdAndWorkspaceId(long connectionId, long workspaceId, Pageable pageable);

    /** For the removal of a workspace. A disconnect keeps the runs. */
    @Modifying
    @Query("DELETE FROM SyncJob j WHERE j.workspaceId = :workspaceId")
    void deleteAllByWorkspaceId(@Param("workspaceId") long workspaceId);

    boolean existsByWorkspaceIdAndStatusIn(long workspaceId, Collection<SyncJobStatus> statuses);

    boolean existsByWorkspaceIdAndStatusAndKindIn(
            long workspaceId, SyncJobStatus status, Collection<IntegrationKind> kinds);

    /** The one-active-job guard's read: present result means the connection already has a job in flight. */
    Optional<SyncJob> findFirstByWorkspaceIdAndConnectionIdAndStatusInOrderByCreatedAtDesc(
            long workspaceId, long connectionId, Collection<SyncJobStatus> statuses);

    /**
     * Whether a later read of this connection reached its end. One that failed or was cancelled covers nothing, and one
     * of the waiting sources covers only these.
     */
    @Query("""
        SELECT COUNT(j) > 0 FROM SyncJob j
        WHERE j.workspaceId = :workspaceId AND j.connectionId = :connectionId AND j.type = :type
          AND j.createdAt >= :since AND j.status IN :successful AND j.trigger <> SYSTEM
        """)
    boolean hasReadSince(
            long workspaceId, long connectionId, SyncJobType type, Instant since, Collection<SyncJobStatus> successful);

    /** Most recent job that has actually finished — the source for connection health derivation. */
    Optional<SyncJob> findFirstByWorkspaceIdAndConnectionIdAndStatusInOrderByFinishedAtDesc(
            long workspaceId, long connectionId, Collection<SyncJobStatus> statuses);

    record AdminLatestSync(long workspaceId, Instant finishedAt) {}

    @WorkspaceAgnostic("Instance administration reads completion times only for the selected team workspaces")
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.work.sync.SyncJobRepository$AdminLatestSync(
            j.workspaceId, MAX(j.finishedAt))
        FROM SyncJob j
        WHERE j.workspaceId IN :workspaceIds AND j.status IN :successful AND j.finishedAt IS NOT NULL
        GROUP BY j.workspaceId
        """)
    List<AdminLatestSync> findAdminLatestSync(Collection<Long> workspaceIds, Collection<SyncJobStatus> successful);

    /** Most recent finished job of one of {@code types}. */
    Optional<SyncJob> findFirstByWorkspaceIdAndConnectionIdAndTypeInAndStatusInOrderByFinishedAtDesc(
            long workspaceId, long connectionId, Collection<SyncJobType> types, Collection<SyncJobStatus> statuses);

    /**
     * Zombie sweep across every workspace: {@code PENDING}/{@code RUNNING} jobs whose lease
     * (heartbeat, falling back to creation time before the first heartbeat lands) is stale. Only of the tools whose
     * jobs do not continue.
     */
    @WorkspaceAgnostic("Cross-workspace zombie sweep; caller is the @ConditionalOnServerRole sweeper")
    @Query(
            value = "SELECT * FROM sync_job WHERE status IN ('PENDING', 'RUNNING') AND kind IN (:kinds) "
                    + "AND (COALESCE(heartbeat_at, created_at) < now() - make_interval(secs => :leaseTtlSeconds) "
                    + UNCLAIMED + ")",
            nativeQuery = true)
    List<SyncJob> findAbandoned(
            @Param("kinds") Collection<String> kinds, @Param("leaseTtlSeconds") long leaseTtlSeconds);

    /**
     * Same as {@link #findAbandoned} but scoped to one connection — run inline before the
     * one-active-job guard rejects a manual trigger, so a crashed prior run never blocks
     * "Sync now" for the full sweep interval.
     */
    @Query(
            value = "SELECT * FROM sync_job WHERE workspace_id = :workspaceId AND connection_id = :connectionId "
                    + "AND status IN ('PENDING', 'RUNNING') "
                    + "AND (COALESCE(heartbeat_at, created_at) < now() - make_interval(secs => :leaseTtlSeconds) "
                    + UNCLAIMED + ")",
            nativeQuery = true)
    List<SyncJob> findAbandonedForConnection(
            @Param("workspaceId") long workspaceId,
            @Param("connectionId") long connectionId,
            @Param("leaseTtlSeconds") long leaseTtlSeconds);

    /**
     * Asks the runner to stop, and ends a job that no server runs. Guarded so that it never touches a job that already
     * reached a terminal status.
     */
    @WorkspaceAgnostic("ID-based cancel flag; jobId is validated against the workspace by the caller first")
    @Modifying(clearAutomatically = true)
    @Query(value = """
            UPDATE sync_job SET cancel_requested = true,
                finished_at = CASE WHEN status = 'PENDING' THEN now() ELSE finished_at END,
                status = CASE WHEN status = 'PENDING' THEN 'CANCELLED' ELSE status END
            WHERE id = :id AND status IN ('PENDING', 'RUNNING')
            """, nativeQuery = true)
    int markCancelRequested(@Param("id") long id);

    /**
     * Closes the active job of a connection that ended, so a connection that comes back can sync at once. The cancel
     * flag also stops a runner on another replica, which reads it at its next heartbeat whatever the status is.
     *
     * @return the id of the job that this call closed
     */
    @Query(value = """
            UPDATE sync_job SET status = 'CANCELLED', cancel_requested = true, finished_at = now(),
                error_summary = :reason
            WHERE workspace_id = :workspaceId AND connection_id = :connectionId AND status IN ('PENDING', 'RUNNING')
            RETURNING id
            """, nativeQuery = true)
    Optional<Long> closeActiveJob(
            @Param("workspaceId") long workspaceId,
            @Param("connectionId") long connectionId,
            @Param("reason") String reason);

    /** Status-guarded bulk reap for the zombie sweep — only rows still in a non-terminal status flip. */
    @WorkspaceAgnostic("ID-based reap; ids come from the cross-workspace zombie sweep")
    @Modifying(clearAutomatically = true)
    @Query(
            value = "UPDATE sync_job SET status = 'FAILED', finished_at = now(), error_summary = :reason "
                    + "WHERE id = :id AND status IN ('PENDING', 'RUNNING') "
                    + "AND (COALESCE(heartbeat_at, created_at) < now() - make_interval(secs => :leaseTtlSeconds) "
                    + UNCLAIMED + ")",
            nativeQuery = true)
    int markAbandoned(
            @Param("id") long id, @Param("reason") String reason, @Param("leaseTtlSeconds") long leaseTtlSeconds);

    /** Takes the maintenance barrier for the transaction; false while a migration runs or waits. Reads no table. */
    @WorkspaceAgnostic("Reads a database-wide advisory lock and no table")
    @Query(value = "SELECT " + MaintenanceBarrier.LIFTED, nativeQuery = true)
    boolean maintenanceBarrierLifted();

    /**
     * Takes nothing while a database migration runs ({@link MaintenanceBarrier}): the job then stays PENDING. A job that
     * continues keeps its first start, and it finds each source that was added before this claim.
     */
    @WorkspaceAgnostic("ID-based PENDING claim; jobId comes from the job created by the caller")
    @Modifying(clearAutomatically = true)
    @Query(
            value = "UPDATE sync_job SET status = 'RUNNING', held_by = :hold, again = false, "
                    + "started_at = COALESCE(started_at, now()), heartbeat_at = now() "
                    + "WHERE id = :id AND status = 'PENDING' AND " + MaintenanceBarrier.LIFTED,
            nativeQuery = true)
    int markRunning(@Param("id") long id, @Param("hold") UUID hold);

    /**
     * Terminal transition, compare-and-set on {@code status IN :activeStatuses} so a late writer cannot
     * overwrite a row that already finished, and on the hold, so a server that lost the job cannot end it. A job that
     * never ran has no hold.
     *
     * <p>Deliberately does not filter on {@code cancelRequested}: the outcome belongs to the runner that
     * executed the body (see {@code SyncJobService#executeBody}), so a cancel request the runner never
     * honored must not turn its reported outcome into CANCELLED.
     */
    @WorkspaceAgnostic("ID-based terminal transition; jobId comes from the active in-process handle")
    @Modifying(clearAutomatically = true)
    @Query("UPDATE SyncJob j SET j.status = :status, j.finishedAt = instant, j.errorSummary = :errorSummary, "
            + "j.itemsProcessed = :itemsProcessed, j.itemsTotal = :itemsTotal, j.progress = :progress "
            + "WHERE j.id = :id AND j.status IN :activeStatuses AND j.heldBy IS NOT DISTINCT FROM :hold")
    int completeActiveJob(
            @Param("id") long id,
            @Param("hold") @Nullable UUID hold,
            @Param("status") SyncJobStatus status,
            @Param("errorSummary") @Nullable String errorSummary,
            @Param("itemsProcessed") @Nullable Integer itemsProcessed,
            @Param("itemsTotal") @Nullable Integer itemsTotal,
            @Param("progress") Map<String, Object> progress,
            @Param("activeStatuses") Collection<SyncJobStatus> activeStatuses);

    /** The progress of the job, while this hold runs it. */
    @WorkspaceAgnostic("Names one claim; the hold comes from the in-process job handle registry")
    @Modifying(clearAutomatically = true)
    @Query("UPDATE SyncJob j SET j.itemsProcessed = :itemsProcessed, j.itemsTotal = :itemsTotal, "
            + "j.progress = :progress WHERE j.id = :id AND j.heldBy = :hold AND j.status = RUNNING")
    int recordProgress(
            @Param("id") long id,
            @Param("hold") UUID hold,
            @Param("itemsProcessed") @Nullable Integer itemsProcessed,
            @Param("itemsTotal") @Nullable Integer itemsTotal,
            @Param("progress") Map<String, Object> progress);

    /** Bulk lease touch for every currently-registered in-JVM handle (the 60s heartbeat scheduler). */
    @WorkspaceAgnostic("Names claims; the holds come from the in-process job handle registry")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(
            value = "UPDATE sync_job SET heartbeat_at = now() WHERE held_by IN (:holds) AND status = 'RUNNING'",
            nativeQuery = true)
    int touchHeartbeat(@Param("holds") Collection<UUID> holds);

    /** Cancel-flag projection, read back on the same heartbeat pass so a cancel request reaches the runner. */
    interface CancelFlagProjection {
        Long getId();

        boolean isCancelRequested();

        /** The claim that holds the job now, which can be of another server. */
        @Nullable
        UUID getHeldBy();
    }

    @WorkspaceAgnostic("ID-based cancel-flag refresh; ids come from the in-process job handle registry")
    @Query("SELECT j.id AS id, j.cancelRequested AS cancelRequested, j.heldBy AS heldBy "
            + "FROM SyncJob j WHERE j.id IN :ids")
    List<CancelFlagProjection> findCancelFlags(@Param("ids") Collection<Long> ids);

    /**
     * Keep the newest jobs in the same order as the history page. An active one is never history, and the schedule
     * needs the newest full request.
     */
    @Modifying
    @Query(value = """
            DELETE FROM sync_job WHERE workspace_id = :workspaceId AND connection_id = :connectionId
              AND status NOT IN ('PENDING', 'RUNNING') AND id NOT IN (
                SELECT id FROM sync_job WHERE workspace_id = :workspaceId AND connection_id = :connectionId
                ORDER BY created_at DESC, id DESC LIMIT :limit)
              AND id NOT IN (
                SELECT id FROM sync_job WHERE workspace_id = :workspaceId AND connection_id = :connectionId
                  AND
            """ + SyncRunRepository.FULL_REQUEST + """
                ORDER BY created_at DESC, id DESC LIMIT 1)
            """, nativeQuery = true)
    int pruneOldJobs(
            @Param("workspaceId") long workspaceId,
            @Param("connectionId") long connectionId,
            @Param("limit") int limit);
}
