package de.tum.cit.aet.hephaestus.context.sync;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycleEvent;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.SyncConnections;
import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.SmartLifecycle;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Shared sync-job execution template. Bookkeeping uses {@link TransactionTemplate} because methods
 * self-invoke; long-running runner bodies execute outside a transaction.
 */
@Service
public class SyncJobService implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(SyncJobService.class);

    private static final int RETENTION_LIMIT = 50;

    private final SyncJobRepository syncJobRepository;
    private final SyncConnections syncConnections;
    private final SyncRequests requests;
    private final TransactionTemplate transactionTemplate;
    private final SyncJobOutcomes outcomes;

    /**
     * A cancel on this server can reach the runner before the next heartbeat.
     *
     * <p>Deliberately holds the handle only — never the runner's {@link Thread}. Cancellation here is
     * cooperative by construction: an interrupt is a no-op on a platform thread blocked in a pgjdbc
     * socket read (the case where it would be useful), and on a virtual thread it closes the socket
     * out from under the driver, which would destroy the runner's own terminal write.
     */
    private final Map<Long, SyncJobHandle> activeHandles = new ConcurrentHashMap<>();

    private final AtomicBoolean running = new AtomicBoolean(true);

    /**
     * Source of "now" handed to every {@link SyncJobHandle} for its write-throttle window. Held here
     * rather than injected as a Spring bean because this service loads in every runtime role and the
     * {@code Clock} bean is server-role-scoped; tests use the package-private constructor to advance a
     * controllable clock instead of sleeping.
     */
    private final Clock clock;

    // @Autowired marks this as the constructor Spring injects; the second (Clock-taking) constructor is a
    // test seam, so without this marker Spring sees two candidates and falls back to a no-arg it can't find.
    @Autowired
    public SyncJobService(
            SyncJobRepository syncJobRepository,
            SyncRunRepository syncRunRepository,
            SyncConnections syncConnections,
            SyncRequests requests,
            TransactionTemplate transactionTemplate) {
        this(syncJobRepository, syncRunRepository, syncConnections, requests, transactionTemplate, Clock.systemUTC());
    }

    SyncJobService(
            SyncJobRepository syncJobRepository,
            SyncRunRepository syncRunRepository,
            SyncConnections syncConnections,
            SyncRequests requests,
            TransactionTemplate transactionTemplate,
            Clock clock) {
        this.syncJobRepository = syncJobRepository;
        this.syncConnections = syncConnections;
        this.requests = requests;
        this.transactionTemplate = transactionTemplate;
        this.outcomes = new SyncJobOutcomes(syncJobRepository, syncRunRepository, transactionTemplate);
        this.clock = clock;
    }

    public record Started(SyncJob job, SyncJobHandle handle, long generation) {}

    /** The caller holds the active workspace and connection in the claim transaction. */
    @Nullable
    Started claim(long workspaceId, long jobId, long generation) {
        UUID hold = UUID.randomUUID();
        if (syncJobRepository.markRunning(jobId, hold, workspaceId) == 0) return null;
        SyncJob job =
                syncJobRepository.findByIdAndWorkspaceId(jobId, workspaceId).orElseThrow();
        SyncJobHandle handle = new SyncJobHandle(
                jobId,
                workspaceId,
                (id, token, processed, total, detail) ->
                        persistProgress(workspaceId, id, token, processed, total, detail),
                clock);
        handle.claimed(hold, job.getStartedAt(), job.getType() == SyncJobType.INITIAL);
        // The previous release only marked a waiting job that an admin canceled.
        handle.refreshCancellation(job.isCancelRequested());
        return new Started(job, handle, generation);
    }

    /** Only the runner can say that a cancel stopped its work. A late request cannot undo a completed read. */
    void runClaimed(Started claimed, Consumer<? super SyncJobHandle> body) {
        try {
            runHeld(claimed, body);
        } finally {
            pruneRetention(claimed.job().getWorkspaceId(), claimed.job().getConnectionId());
        }
    }

    /** Also true for a job that ended here and whose outcome is not stored yet. */
    boolean runsHere(long jobId) {
        return activeHandles.containsKey(jobId) || outcomes.isUnsettled(jobId);
    }

    private void runHeld(Started started, Consumer<? super SyncJobHandle> body) {
        long jobId = started.job().getId();
        SyncJobHandle handle = started.handle();
        activeHandles.put(jobId, handle);
        try {
            SyncJobStatus outcome;
            @Nullable String summary = null;
            try {
                if (running.get()) {
                    SyncRunFence.run(
                            started.job(),
                            started.generation(),
                            Objects.requireNonNull(handle.hold()),
                            () -> body.accept(handle));
                } else {
                    handle.refreshCancellation(true);
                    handle.reportCancelled();
                }
                outcome = handle.cancelledReported()
                        ? SyncJobStatus.CANCELLED
                        : handle.warningsReported() ? SyncJobStatus.SUCCEEDED_WITH_WARNINGS : SyncJobStatus.SUCCEEDED;
            } catch (SyncRunLostException lost) {
                log.info("Sync job {} stops here, because another server can continue it", jobId);
                return;
            } catch (Exception e) {
                if (handle.cancelledReported()) {
                    log.info(
                            "Sync job {} aborted after its runner observed cancellation: {}",
                            jobId,
                            e.getClass().getName());
                    outcome = SyncJobStatus.CANCELLED;
                } else {
                    log.warn("Sync job {} failed: {}", jobId, e.getClass().getName(), e);
                    outcome = SyncJobStatus.FAILED;
                    summary = SyncJobOutcomes.summarize(e);
                }
            }
            // The runner's outcome, kept apart from the write that records it: a refused write is retried, never
            // turned into a failure of the sync.
            if (canContinue(outcome, started.job())) {
                outcomes.release(started);
            } else {
                outcomes.settle(jobId, outcome, summary, handle);
            }
        } finally {
            activeHandles.remove(jobId);
        }
    }

    /**
     * Whether a stop of the server or a pause of the workspace or the connection ended the body early. A stop interrupts the thread, so
     * the body can throw. A pause refuses each page, so the runner ends with a warning or an error that is
     * none. A real error comes back on the next run.
     */
    private boolean canContinue(SyncJobStatus outcome, SyncJob job) {
        if (!running.get() && !SyncJobStatus.SUCCESSFUL.contains(outcome)) return true;
        return outcome != SyncJobStatus.SUCCEEDED && !requests.canStart(job.getWorkspaceId(), job.getConnectionId());
    }

    /**
     * Cooperative cancel: flips {@code cancel_requested} and, if the job is running in THIS JVM,
     * refreshes its handle immediately (no need to wait out the 60s lease-heartbeat sweep for the
     * common case where the request lands on the same pod that's executing the job).
     *
     * @throws EntityNotFoundException     if the job doesn't exist in this workspace
     * @throws SyncStateConflictException if the job is already terminal (409)
     */
    public void requestCancel(long workspaceId, long jobId) {
        transactionTemplate.executeWithoutResult(status -> {
            SyncJob job = syncJobRepository
                    .findByIdAndWorkspaceId(jobId, workspaceId)
                    .orElseThrow(() -> new EntityNotFoundException("SyncJob", jobId));
            if (!SyncJobStatus.ACTIVE.contains(job.getStatus())) {
                throw new SyncStateConflictException("Cannot cancel sync job " + jobId
                        + ". It already has the terminal status " + job.getStatus() + ".");
            }
            // Targeted UPDATE (not a full-row save): a full save would write back this stale
            // snapshot's status column and could resurrect a job that the executor just completed.
            if (syncJobRepository.markCancelRequested(jobId, workspaceId) == 0) {
                throw new SyncStateConflictException(
                        "Cannot cancel sync job " + jobId + ". It completed at the same time.");
            }
        });

        notifyLocalRunner(jobId);
    }

    /**
     * Closes the job of a connection that ends, in the transaction of the end. The end does not wait for the runner:
     * the lock on the connection refuses what the runner still tries to store, and the runner stops when it sees the
     * cancellation.
     */
    @EventListener
    public void onConnectionEnded(ConnectionLifecycleEvent.Deactivated event) {
        transactionTemplate.executeWithoutResult(status -> syncConnections
                .findForSync(event.workspaceId(), event.connectionId())
                .filter(row -> row.state() == ConnectionState.DISCONNECTED && row.generation() == event.generation())
                .flatMap(row ->
                        syncJobRepository.closeActiveJob(event.workspaceId(), event.connectionId(), CONNECTION_ENDED))
                .ifPresent(jobId -> TransactionCallbacks.afterCommit(() -> notifyLocalRunner(jobId))));
    }

    /**
     * Hands a committed cancel request to the runner immediately when the job is executing in THIS
     * JVM, so the common single-pod case does not wait out the 60s lease-heartbeat sweep.
     */
    private void notifyLocalRunner(long jobId) {
        SyncJobHandle handle = activeHandles.get(jobId);
        if (handle != null) {
            handle.refreshCancellation(true);
        }
    }

    /**
     * Touches {@code heartbeat_at} for every job currently executing in this JVM, and refreshes each
     * handle's {@code cancelRequested} flag from the database in the same pass — the cross-pod path for
     * a cancel request landing on a different pod than the one executing the job.
     */
    @OrganizationJob
    @Scheduled(fixedDelay = 60, initialDelay = 60, timeUnit = TimeUnit.SECONDS)
    @WorkspaceAgnostic("Refreshes only leases registered in this JVM; job ids are globally unique")
    public void refreshLeases() {
        outcomes.retryUnsettled();
        if (activeHandles.isEmpty()) {
            return;
        }
        activeHandles.entrySet().stream()
                .filter(entry -> entry.getValue().inCurrentOrganization())
                .collect(Collectors.groupingBy(entry -> entry.getValue().workspaceId()))
                .forEach((workspace, jobs) ->
                        OrganizationJobs.workspace(workspace).run(() -> refresh(workspace, jobs)));
    }

    private void refresh(long workspaceId, List<Map.Entry<Long, SyncJobHandle>> jobs) {
        List<Long> ids = jobs.stream().map(Map.Entry::getKey).toList();
        List<UUID> holds = jobs.stream()
                .map(entry -> entry.getValue().hold())
                .filter(Objects::nonNull)
                .toList();
        try {
            transactionTemplate.executeWithoutResult(status -> {
                syncJobRepository.touchHeartbeat(holds, workspaceId);
                for (SyncJobRepository.CancelFlagProjection projection :
                        syncJobRepository.findCancelFlags(ids, workspaceId)) {
                    SyncJobHandle handle = activeHandles.get(projection.getId());
                    if (handle != null) {
                        boolean lost = !Objects.equals(projection.getHeldBy(), handle.hold());
                        handle.refreshCancellation(lost || projection.isCancelRequested());
                    }
                }
            });
        } catch (Exception e) {
            // Visible, not silent: a stalled heartbeat risks another server taking a healthy job.
            log.warn(
                    "Sync job lease heartbeat failed for {} job(s): {}",
                    ids.size(),
                    e.getClass().getName());
        }
    }

    @Override
    public void start() {
        running.set(true);
    }

    @Override
    public void stop() {
        stop(() -> {});
    }

    /**
     * Requests cancellation of every job this JVM is running, in memory only, so a runner polling
     * {@link SyncJobHandle#isCancellationRequested()} aborts promptly. It does not write
     * {@code cancel_requested}: that column records a lasting request to stop, and the admin pages show it as
     * "Stopping". A stopped runner releases its job. If it cannot do so, another server can take the row after
     * three missed heartbeats. The sync executor drains the runners at a lower lifecycle phase.
     */
    @Override
    public void stop(Runnable callback) {
        try {
            if (!running.compareAndSet(true, false)) {
                return;
            }
            List<Long> jobIds = List.copyOf(activeHandles.keySet());
            if (jobIds.isEmpty()) {
                return;
            }
            log.info("Requesting cancellation of {} in-flight sync job(s) for application shutdown", jobIds.size());
            for (Long jobId : jobIds) {
                notifyLocalRunner(jobId);
            }
        } finally {
            callback.run();
        }
    }

    @Override
    public boolean isRunning() {
        return running.get();
    }

    /**
     * Stops just before the web server's graceful drain. An open live-update stream keeps that drain
     * waiting until its phase timeout, so stopping after it would leave an in-flight sync unasked for
     * that whole time. The executors and the task scheduler, which drain the bodies, still stop later.
     */
    @Override
    public int getPhase() {
        return WebServerApplicationContext.GRACEFUL_SHUTDOWN_PHASE + 1;
    }

    /** Why a sync ended whose connection ended, for the admin who reads its history. */
    static final String CONNECTION_ENDED = "The connection ended, so Hephaestus stopped this sync.";

    private void persistProgress(
            long workspaceId,
            long jobId,
            UUID hold,
            @Nullable Integer itemsProcessed,
            @Nullable Integer itemsTotal,
            Map<String, Object> progressDetail) {
        transactionTemplate.executeWithoutResult(status ->
                syncJobRepository.recordProgress(jobId, hold, itemsProcessed, itemsTotal, progressDetail, workspaceId));
    }

    /**
     * Trailing edge of {@link SyncJobHandle}'s write throttle, for every job whose body is running in
     * this JVM.
     *
     * <p>Runs on the existing handle registry rather than a per-handle timer: the registry is already
     * the set of locally-owned jobs, already swept for lease heartbeats, and a flush is a no-op for a
     * handle with nothing buffered. A 1s tick against the handle's 2s interval means a suppressed
     * update lands 2–3s after it was reported instead of waiting for the runner's next call — which,
     * once a runner goes quiet after a phase boundary, could otherwise be minutes.
     */
    @OrganizationJob
    @Scheduled(fixedDelay = 1, initialDelay = 1, timeUnit = TimeUnit.SECONDS)
    @WorkspaceAgnostic("Flushes only progress buffered by handles registered in this JVM")
    public void flushBufferedProgress() {
        if (activeHandles.isEmpty()) {
            return;
        }
        for (SyncJobHandle handle : List.copyOf(activeHandles.values())) {
            try {
                if (handle.inCurrentOrganization())
                    OrganizationJobs.workspace(handle.workspaceId()).run(handle::flushIfDue);
            } catch (Exception e) {
                // A progress write is an observability nicety; it must never take down the sweep and
                // stall every other job's flush behind it.
                log.debug("Trailing progress flush failed: {}", e.toString());
            }
        }
    }

    private void pruneRetention(long workspaceId, long connectionId) {
        try {
            transactionTemplate.executeWithoutResult(
                    status -> syncJobRepository.pruneOldJobs(workspaceId, connectionId, RETENTION_LIMIT));
        } catch (Exception e) {
            log.warn(
                    "Sync job retention prune failed for connection {}: {}",
                    connectionId,
                    e.getClass().getName());
        }
    }
}
