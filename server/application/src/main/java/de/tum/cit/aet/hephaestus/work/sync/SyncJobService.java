package de.tum.cit.aet.hephaestus.work.sync;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionAccessRestoredEvent;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycleEvent;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.SyncConnections;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.errors.MaintenanceInProgressException;
import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.SmartLifecycle;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Shared sync-job execution template. Bookkeeping uses {@link TransactionTemplate} because methods
 * self-invoke; long-running runner bodies execute outside a transaction.
 */
@Service
public class SyncJobService implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(SyncJobService.class);

    private static final Duration ABANDON_THRESHOLD = Duration.ofMinutes(15);

    private static final int RETENTION_LIMIT = 50;

    private static final Set<SyncJobType> FORWARD_SYNC_TYPES = Set.of(SyncJobType.INITIAL, SyncJobType.RECONCILIATION);

    private final SyncJobRepository syncJobRepository;
    private final SyncConnections syncConnections;
    private final SyncRequests requests;
    private final ApplicationEventPublisher eventPublisher;
    private final TransactionTemplate transactionTemplate;
    private final SyncJobOutcomes outcomes;

    /**
     * Handles of the jobs whose bodies are executing in THIS JVM, by job id. Registration is what
     * makes a job "locally owned": {@link #reapAbandoned} skips these rows, and cancel requests
     * landing on this pod reach the runner through the handle instead of waiting out the lease
     * heartbeat.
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
            ApplicationEventPublisher eventPublisher,
            TransactionTemplate transactionTemplate) {
        this(
                syncJobRepository,
                syncRunRepository,
                syncConnections,
                requests,
                eventPublisher,
                transactionTemplate,
                Clock.systemUTC());
    }

    SyncJobService(
            SyncJobRepository syncJobRepository,
            SyncRunRepository syncRunRepository,
            SyncConnections syncConnections,
            SyncRequests requests,
            ApplicationEventPublisher eventPublisher,
            TransactionTemplate transactionTemplate,
            Clock clock) {
        this.syncJobRepository = syncJobRepository;
        this.syncConnections = syncConnections;
        this.requests = requests;
        this.eventPublisher = eventPublisher;
        this.transactionTemplate = transactionTemplate;
        this.outcomes = new SyncJobOutcomes(syncJobRepository, syncRunRepository, eventPublisher, transactionTemplate);
        this.clock = clock;
    }

    public record Started(SyncJob job, SyncJobHandle handle) {}

    /**
     * Creates a PENDING job that the caller runs at once, after reaping a stale predecessor. {@link SyncRuns} starts the
     * jobs of a tool that names its schedule.
     */
    public Started beginJob(SyncJobRequest request) {
        return beginJob(request, null).orElseThrow();
    }

    /** Compare a repeated or late fact under the same locks that admit the job. */
    public Optional<Started> beginJob(SyncJobRequest request, @Nullable ConnectionAccessRestoredEvent event) {
        // Before the reap reads the job table, which a migration may hold: the refusal does not wait for it.
        if (!Boolean.TRUE.equals(transactionTemplate.execute(status -> syncJobRepository.maintenanceBarrierLifted())))
            throw new MaintenanceInProgressException();
        transactionTemplate.executeWithoutResult(status -> reapAbandoned(syncJobRepository.findAbandonedForConnection(
                request.workspaceId(), request.connectionId(), ABANDON_THRESHOLD.toSeconds())));
        return requests.request(request, event).map(job -> new Started(job, handleOf(job)));
    }

    SyncJobHandle handleOf(SyncJob job) {
        return new SyncJobHandle(job.getId(), this::persistProgress, clock);
    }

    /**
     * Runs a prepared job body and records its terminal outcome instead of propagating runner failures.
     *
     * <p>The rule for a body that RAN: its outcome is the <em>runner's</em> to report, never a
     * canceller's. Only a body that called {@link SyncJobHandle#reportCancelled()} is recorded
     * CANCELLED. A body that returns normally is SUCCEEDED even if a cancel request committed while it
     * was finishing — from any replica, or from {@link #stop()} — because its work is done and its
     * watermarks are advanced, and calling that "cancelled" would hide a real success from
     * {@code lastSuccessfulJob}. A body that throws is FAILED with the real reason, even mid-shutdown:
     * a vendor error that happens to land during a deploy is a vendor error. A job that continues ({@link #runClaimed})
     * goes back to wait instead.
     *
     * <p>The one case this method decides itself is a body that never ran at all: if shutdown began
     * before the body was invoked, nothing was attempted, so CANCELLED is the honest record and there
     * is no runner report to defer to.
     *
     * <p>Cancellation is therefore a <em>request</em>, not an outcome: {@code cancel_requested} asks the
     * runner to stop, and only the runner's own report decides whether it did. The end of the connection is the
     * exception ({@link #onConnectionEnded}): it closes the job itself, and a later report changes nothing.
     *
     * @return whether the request for this sync is answered. It is not if the body never ran, or if a stop of the server
     *     interrupted it
     */
    public boolean executeBody(Started started, Consumer<? super SyncJobHandle> body) {
        long jobId = started.job().getId();
        SyncJobHandle handle = started.handle();
        try {
            MarkRunningResult start;
            try {
                start = markRunning(started);
            } catch (DataAccessException | TransactionException e) {
                // The claim could not be written, as while a migration holds the table or no database connection is
                // free: nothing was attempted.
                log.warn("Sync job {} could not start: {}", jobId, e.getClass().getName());
                outcomes.settle(jobId, SyncJobStatus.CANCELLED, DATABASE_BUSY, handle);
                return false;
            }
            if (start.barred()) {
                // A database migration ran, so nothing was attempted: the honest record is CANCELLED, as at shutdown.
                outcomes.settle(jobId, SyncJobStatus.CANCELLED, MIGRATION_RAN, handle);
                return false;
            }
            if (!start.started()) {
                // Somebody cancelled the job before it ran, so it does not start again.
                return start.cancelRequested();
            }
            handle.refreshCancellation(start.cancelRequested());
            SyncJobStatus outcome = runHeld(started, body, false);
            // A stop of the server can end a sync early, and that one starts again. A failure or an admin's cancel does
            // not.
            return outcome != null && (SyncJobStatus.SUCCESSFUL.contains(outcome) || running.get());
        } finally {
            pruneRetention(started.job().getWorkspaceId(), started.job().getConnectionId());
        }
    }

    /**
     * Runs the body of a job that {@link SyncRuns} claimed. The outcome is recorded as in {@link #executeBody}, except
     * that the job goes back to wait if the server stops it or its workspace paused.
     */
    void runClaimed(Started claimed, Consumer<? super SyncJobHandle> body) {
        try {
            runHeld(claimed, body, true);
        } finally {
            pruneRetention(claimed.job().getWorkspaceId(), claimed.job().getConnectionId());
        }
    }

    /** Also true for a job that ended here and whose outcome is not stored yet. */
    boolean runsHere(long jobId) {
        return activeHandles.containsKey(jobId) || outcomes.isUnsettled(jobId);
    }

    /** @return the outcome of the body, or null if this server lost the job */
    private @Nullable SyncJobStatus runHeld(
            Started started, Consumer<? super SyncJobHandle> body, boolean waitsToContinue) {
        long jobId = started.job().getId();
        SyncJobHandle handle = started.handle();
        // Register only once the job is RUNNING, so a rejected dispatch cannot keep a PENDING
        // lease alive and the reaper's local-ownership skip only covers bodies that really started.
        activeHandles.put(jobId, handle);
        try {
            SyncJobStatus outcome;
            @Nullable String summary = null;
            try {
                if (running.get()) {
                    SyncRunFence.run(jobId, Objects.requireNonNull(handle.hold()), () -> body.accept(handle));
                } else {
                    // Shutdown began before the body ran. Nothing was attempted, so this runner can
                    // honestly report CANCELLED itself — no interrupt, no outcome written by a canceller.
                    handle.refreshCancellation(true);
                    handle.reportCancelled();
                }
                outcome = handle.cancelledReported()
                        ? SyncJobStatus.CANCELLED
                        : handle.warningsReported() ? SyncJobStatus.SUCCEEDED_WITH_WARNINGS : SyncJobStatus.SUCCEEDED;
            } catch (SyncRunLostException lost) {
                log.info("Sync job {} stops here, because another server can continue it", jobId);
                return null;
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
            if (waitsToContinue && canContinue(outcome, started.job())) {
                outcomes.release(started);
            } else {
                outcomes.settle(jobId, outcome, summary, handle);
            }
            return outcome;
        } finally {
            activeHandles.remove(jobId);
        }
    }

    /**
     * Whether a stop of the server or a pause of the workspace ended the body early. A stop interrupts the thread, so
     * the body can throw. A paused workspace refuses each page, so the runner ends with a warning or an error that is
     * none. A real error comes back on the next run.
     */
    private boolean canContinue(SyncJobStatus outcome, SyncJob job) {
        if (!running.get() && !SyncJobStatus.SUCCESSFUL.contains(outcome)) return true;
        return outcome != SyncJobStatus.SUCCEEDED && !requests.isWorkspaceActive(job.getWorkspaceId());
    }

    public void failStarted(Started started, String reason) {
        outcomes.end(started.job().getId(), SyncJobStatus.FAILED, reason, started.handle());
    }

    public void run(SyncJobRequest request, Consumer<? super SyncJobHandle> body) {
        Started started = beginJob(request);
        executeBody(started, body);
    }

    /**
     * When the connection's last successful forward sync ({@code INITIAL} or {@code RECONCILIATION}) finished. A
     * {@code BACKFILL} reads only older history, so it does not bring the connection up to date.
     */
    public Optional<Instant> lastForwardSyncSucceededAt(long workspaceId, long connectionId) {
        return syncJobRepository
                .findFirstByWorkspaceIdAndConnectionIdAndTypeInAndStatusInOrderByFinishedAtDesc(
                        workspaceId, connectionId, FORWARD_SYNC_TYPES, SyncJobStatus.SUCCESSFUL)
                .map(SyncJob::getFinishedAt);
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
            if (syncJobRepository.markCancelRequested(jobId) == 0) {
                throw new SyncStateConflictException(
                        "Cannot cancel sync job " + jobId + ". It completed at the same time.");
            }
            publish(workspaceId, job.getConnectionId(), job.getKind(), SyncStateChangedEvent.Scope.JOB);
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
                .ifPresent(jobId -> {
                    publish(event.workspaceId(), event.connectionId(), event.kind(), SyncStateChangedEvent.Scope.JOB);
                    TransactionCallbacks.afterCommit(() -> notifyLocalRunner(jobId));
                }));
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
    @Scheduled(fixedDelay = 60, initialDelay = 60, timeUnit = TimeUnit.SECONDS)
    @WorkspaceAgnostic("Refreshes only leases registered in this JVM; job ids are globally unique")
    public void refreshLeases() {
        outcomes.retryUnsettled();
        if (activeHandles.isEmpty()) {
            return;
        }
        List<Long> ids = List.copyOf(activeHandles.keySet());
        List<UUID> holds = activeHandles.values().stream()
                .map(SyncJobHandle::hold)
                .filter(Objects::nonNull)
                .toList();
        try {
            transactionTemplate.executeWithoutResult(status -> {
                syncJobRepository.touchHeartbeat(holds);
                for (SyncJobRepository.CancelFlagProjection projection : syncJobRepository.findCancelFlags(ids)) {
                    SyncJobHandle handle = activeHandles.get(projection.getId());
                    if (handle != null) {
                        boolean lost = !Objects.equals(projection.getHeldBy(), handle.hold());
                        handle.refreshCancellation(lost || projection.isCancelRequested());
                    }
                }
            });
        } catch (Exception e) {
            // Visible, not silent: a stalled heartbeat risks the zombie sweep reaping a healthy job.
            log.warn(
                    "Sync job lease heartbeat failed for {} job(s): {}",
                    ids.size(),
                    e.getClass().getName());
        }
    }

    /**
     * Full cross-workspace sweep, called by {@link SyncJobZombieSweeper} on startup and hourly.
     *
     * @param kinds the tools whose jobs do not continue
     * @return number of jobs reaped
     */
    public int reapAbandonedJobs(Set<IntegrationKind> kinds) {
        var names = kinds.stream().map(Enum::name).toList();
        Integer reaped = transactionTemplate.execute(
                status -> reapAbandoned(syncJobRepository.findAbandoned(names, ABANDON_THRESHOLD.toSeconds())));
        return reaped == null ? 0 : reaped;
    }

    private int reapAbandoned(List<SyncJob> stale) {
        if (stale.isEmpty()) {
            return 0;
        }
        int reaped = 0;
        for (SyncJob job : stale) {
            if (activeHandles.containsKey(job.getId())) {
                // A live runner in THIS JVM still owns the job, so it is not abandoned — a stale lease
                // here only means the heartbeat scheduler was briefly starved, never that the work died.
                // Leave the row ACTIVE: the runner finishes on its own. Reaping it here would
                // kill a healthy sync — e.g. a "Sync now" click running the inline reap first.
                continue;
            }
            int updated = syncJobRepository.markAbandoned(
                    job.getId(),
                    "Abandoned. The job sent no heartbeat, probably because the pod restarted.",
                    ABANDON_THRESHOLD.toSeconds());
            if (updated == 0) {
                continue;
            }
            reaped++;
            publish(job.getWorkspaceId(), job.getConnectionId(), job.getKind(), SyncStateChangedEvent.Scope.JOB);
        }
        // Only page when work was actually reaped: every candidate can be locally-owned or
        // heartbeat-refreshed, leaving reaped==0, and a WARN there would be a false alert
        // (mirrors SyncJobZombieSweeper.sweep's guard).
        if (reaped > 0) {
            log.warn("Reaped {} abandoned sync job(s)", reaped);
        }
        return reaped;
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
     * "Stopping". A job that this shutdown stops for good is reaped as abandoned, which names the restart.
     *
     * <p>It does <em>not</em> report an outcome on the runner's behalf, and it does not interrupt
     * anyone. Consequences, accepted deliberately:
     *
     * <ul>
     *   <li>A runner that notices the flag aborts cooperatively and writes its own CANCELLED row, or puts a job that
     *       continues back to wait.
     *   <li>A runner the JVM exits from under leaves its row RUNNING. That row is honest — the work
     *       stopped in an unknown place — and {@link SyncJobZombieSweeper}'s startup sweep reaps it
     *       once the lease expires, or {@link SyncRuns} continues it. Faking CANCELLED here would claim a clean
     *       abort we never observed, and could stamp CANCELLED over a sync that had already finished successfully.
     * </ul>
     *
     * <p>This returns without draining {@link #activeHandles}. The executor that runs a body owns its
     * drain: {@code syncJobExecutor} and {@code syncRunExecutor}, at a lower lifecycle phase, and the task
     * scheduler's termination wait for scheduled jobs and the workspace syncs they wait for
     * ({@code ServerSchedulingConfig}).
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

    /** Why a sync that a database migration kept from starting ended, for the admin who reads its history. */
    static final String MIGRATION_RAN = "Hephaestus was updating its database, so this sync did not start.";

    /** Why a sync whose claim the database refused to write ended, as while a migration held the job table. */
    static final String DATABASE_BUSY = "Hephaestus could not start this sync because its database was busy.";

    /** Why a sync ended whose connection ended, for the admin who reads its history. */
    static final String CONNECTION_ENDED = "The connection ended, so Hephaestus stopped this sync.";

    /** {@code barred}: the job is still PENDING because a database migration runs ({@link SyncJobRepository#markRunning}). */
    private record MarkRunningResult(boolean started, boolean cancelRequested, boolean barred) {}

    private MarkRunningResult markRunning(Started started) {
        long jobId = started.job().getId();
        UUID hold = UUID.randomUUID();
        MarkRunningResult result = transactionTemplate.execute(status -> {
            if (syncJobRepository.markRunning(jobId, hold) == 0) {
                return syncJobRepository
                        .findById(jobId)
                        .map(job -> new MarkRunningResult(
                                false, job.isCancelRequested(), job.getStatus() == SyncJobStatus.PENDING))
                        .orElse(new MarkRunningResult(false, false, false));
            }
            boolean cancelRequested = syncJobRepository.findCancelFlags(List.of(jobId)).stream()
                    .findFirst()
                    .map(SyncJobRepository.CancelFlagProjection::isCancelRequested)
                    .orElse(false);
            return new MarkRunningResult(true, cancelRequested, false);
        });
        if (result == null) return new MarkRunningResult(false, false, false);
        if (result.started()) started.handle().claimed(hold, null);
        return result;
    }

    private void persistProgress(
            long jobId,
            @Nullable Integer itemsProcessed,
            @Nullable Integer itemsTotal,
            Map<String, Object> progressDetail) {
        SyncJobHandle handle = activeHandles.get(jobId);
        UUID hold = handle == null ? null : handle.hold();
        if (hold == null) return;
        transactionTemplate.executeWithoutResult(status -> Optional.of(jobId)
                .filter(id ->
                        syncJobRepository.recordProgress(id, hold, itemsProcessed, itemsTotal, progressDetail) == 1)
                .flatMap(syncJobRepository::findById)
                .ifPresent(job -> {
                    publish(
                            job.getWorkspaceId(),
                            job.getConnectionId(),
                            job.getKind(),
                            SyncStateChangedEvent.Scope.JOB);
                    // Publish RESOURCES on every progress tick, not just at terminal: a running sync writes
                    // rows the whole time it runs, so a counts pane fed only by completeJob would sit still
                    // and then jump to its final numbers. The hub coalesces per-scope at 1s and this write is
                    // already throttled, so the extra hint costs one refetch of a small DTO per tick per
                    // watching admin.
                    publish(
                            job.getWorkspaceId(),
                            job.getConnectionId(),
                            job.getKind(),
                            SyncStateChangedEvent.Scope.RESOURCES);
                }));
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
    @Scheduled(fixedDelay = 1, initialDelay = 1, timeUnit = TimeUnit.SECONDS)
    @WorkspaceAgnostic("Flushes only progress buffered by handles registered in this JVM")
    public void flushBufferedProgress() {
        if (activeHandles.isEmpty()) {
            return;
        }
        for (SyncJobHandle handle : List.copyOf(activeHandles.values())) {
            try {
                handle.flushIfDue();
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

    private void publish(long workspaceId, long connectionId, IntegrationKind kind, SyncStateChangedEvent.Scope scope) {
        eventPublisher.publishEvent(new SyncStateChangedEvent(workspaceId, connectionId, kind, scope));
    }
}
