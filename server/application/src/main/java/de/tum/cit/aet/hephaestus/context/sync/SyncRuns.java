package de.tum.cit.aet.hephaestus.context.sync;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionAccessRestoredEvent;
import de.tum.cit.aet.hephaestus.context.connections.connection.SyncConnections;
import de.tum.cit.aet.hephaestus.context.connections.integrations.IntegrationSync;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncExecutionHandle;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncRun;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncSourceRequests;
import de.tum.cit.aet.hephaestus.context.sync.metrics.SyncMetrics;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.telemetry.metrics.StoredGauges;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.web.errors.MaintenanceInProgressException;
import io.micrometer.core.instrument.Tags;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Starts the sync jobs of each tool that names its schedule ({@link IntegrationSync#schedule}). A PENDING row is a
 * request. Any server takes it, and another server continues it after a stop.
 *
 * <p>Asking and running are two steps. A request only stores the row. {@link #work} is the only place that takes one, on
 * the threads of {@code syncRunExecutor}. A wake after the request saves the wait for the next {@link #tick}.
 *
 * <p>Lock order: workspace, connection, {@code sync_job}, then the rows of a page. The end of a job takes only
 * {@code sync_job}.
 */
@Service
@ConditionalOnServerRole
public class SyncRuns implements SyncSourceRequests {
    static final String SERVER_LOST = "The server stopped three times during this sync.";

    /** A source that waits after a job is read again after this time, so that the jobs do not follow each other. */
    private static final Duration REST = Duration.ofMinutes(5);

    // A long read leaves room for another workspace and for the other tools.
    private static final int RUNS_PER_TOOL = 2;

    private static final Logger log = LoggerFactory.getLogger(SyncRuns.class);

    private final SyncJobService jobs;
    private final SyncRunRepository rows;
    private final SyncJobRepository jobRows;
    private final SyncConnections connections;
    private final SyncRequests requests;
    private final TransactionTemplate transactions;
    private final AsyncTaskExecutor executor;
    private final SyncSchedules schedules;
    private final Map<IntegrationKind, Semaphore> slots = new HashMap<>();

    public SyncRuns(
            SyncJobService jobs,
            SyncRunRepository rows,
            SyncJobRepository jobRows,
            SyncConnections connections,
            SyncRequests requests,
            TransactionTemplate transactions,
            @Qualifier("syncRunExecutor") AsyncTaskExecutor executor,
            SyncSchedules schedules) {
        this.jobs = jobs;
        this.rows = rows;
        this.jobRows = jobRows;
        this.connections = connections;
        this.requests = requests;
        this.transactions = transactions;
        this.executor = executor;
        this.schedules = schedules;
        for (var kind : schedules.runners().keySet()) {
            slots.put(kind, new Semaphore(RUNS_PER_TOOL));
            String cron = runner(kind).schedule();
            // An invalid schedule stops the start, as Spring does for a scheduled method.
            if (!Scheduled.CRON_DISABLED.equals(cron)) CronExpression.parse(cron);
        }
    }

    @Autowired
    void registerWaiting(StoredGauges gauges) {
        var waiting = gauges.rows(SyncMetrics.INTEGRATION_SYNC_OLDEST_WAITING_SECONDS, this::waiting);
        for (var kind : schedules.runners().keySet()) {
            waiting.gauge(
                    SyncMetrics.INTEGRATION_SYNC_OLDEST_WAITING_SECONDS,
                    "Seconds that the oldest eligible sync of this tool has waited. Zero when none waits.",
                    Tags.of("kind", kind.name()),
                    all -> all.stream()
                            .filter(job ->
                                    IntegrationKind.fromName(job.getKind()).equals(kind))
                            .mapToLong(SyncRunRepository.Waiting::getWaitedSeconds)
                            .max()
                            .orElse(0));
        }
    }

    private record Claim(SyncJobService.Started started, WorkspaceConnectionRef source) {}

    /** Whether the jobs of this tool are started here. */
    public boolean continues(IntegrationKind kind) {
        return schedules.runners().containsKey(kind);
    }

    public SyncJobType resumeType(IntegrationKind kind) {
        return runner(kind).initialOnResume() ? SyncJobType.INITIAL : SyncJobType.RECONCILIATION;
    }

    /** As {@link SyncRequests#request}, and a free thread takes the job at once. */
    public Optional<SyncJob> request(SyncJobRequest request, @Nullable ConnectionAccessRestoredEvent event) {
        var job = requests.request(request, event);
        job.ifPresent(created -> wake(created.getKind()));
        return job;
    }

    @TransactionalEventListener(fallbackExecution = true)
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void onSourceAdded(SourceAdded event) {
        if (continues(event.kind())) requestWaiting(event.workspaceId(), event.connectionId(), event.kind());
    }

    /**
     * Reads a new or resumed source at once, or right after the job that runs now. Call it after the commit of the
     * source. It never fails the caller. If the request is refused, {@link #tick} finds the source, or after a failed job
     * the next scheduled read does.
     */
    @Override
    public void sourceAdded(WorkspaceConnectionRef source) {
        requestWaiting(source.workspaceId(), source.connectionId(), source.kind());
    }

    private void requestWaiting(long workspaceId, long connectionId, IntegrationKind kind) {
        try {
            Integer asked = transactions.execute(status -> rows.askAgain(workspaceId, connectionId));
            if (asked == null || asked == 0) request(waitingSources(workspaceId, connectionId, kind), null);
        } catch (SyncJobConflictException waiting) {
            // That job reads its sources only when it starts, so it finds the new one.
        } catch (RuntimeException e) {
            log.warn(
                    "Sync of a new source not requested: workspaceId={}, connectionId={}, failure={}",
                    workspaceId,
                    connectionId,
                    e.getClass().getSimpleName());
        }
    }

    /** Covers a lost wake, a lost server, the schedule and the sources that still wait. */
    @OrganizationJob
    @Scheduled(fixedDelay = 60, initialDelay = 10, timeUnit = TimeUnit.SECONDS)
    @WorkspaceAgnostic("Asks for the due jobs of every workspace; each request and claim is scoped to its own")
    public void tick() {
        if (!jobs.isRunning()) return;
        if (!Boolean.TRUE.equals(transactions.execute(status -> jobRows.maintenanceBarrierLifted()))) return;
        takeFromLostServers();
        if (schedules.runners().isEmpty()) return;
        Instant now = rows.databaseNow();
        for (var connection : connections.findActive(schedules.runners().keySet())) askIfDue(connection, now);
        schedules.runners().keySet().forEach(this::wake);
    }

    /** The jobs that wait and that a server may take. */
    private List<SyncRunRepository.Waiting> waiting() {
        if (schedules.runners().isEmpty()) return List.of();
        return rows.findWaiting(kinds().toArray(String[]::new)).stream()
                .filter(job -> OrganizationJobs.workspace(job.getWorkspaceId())
                        .call(() -> requests.canStart(job.getWorkspaceId(), job.getConnectionId())))
                .toList();
    }

    private void takeFromLostServers() {
        for (var job : rows.findLost()) {
            long jobId = job.getId();
            // After a pause of the database, this server's own jobs can look lost until their next heartbeat.
            if (jobs.runsHere(jobId)) continue;
            OrganizationJobs.workspace(job.getWorkspaceId())
                    .run(() -> transactions.executeWithoutResult(
                            status -> rows.takeFromLostServer(jobId, SERVER_LOST, job.getWorkspaceId())
                                    .ifPresent(taken -> log.warn("Sync job {} lost its server", taken))));
        }
    }

    private void askIfDue(SyncConnections.Active connection, Instant now) {
        OrganizationJobs.workspace(connection.workspaceId()).run(() -> schedule(connection, now));
    }

    private void schedule(SyncConnections.Active connection, Instant now) {
        long workspaceId = connection.workspaceId();
        long connectionId = connection.connectionId();
        try {
            if (!requests.canStart(workspaceId, connectionId)) return;
            SyncJob last = rows.findFirstByWorkspaceIdAndConnectionIdOrderByCreatedAtDescIdDesc(
                            workspaceId, connectionId)
                    .orElse(null);
            if (last != null && !last.getStatus().isTerminal()) return;
            if (schedulePassed(connection, now)) {
                requests.request(
                        new SyncJobRequest(
                                workspaceId,
                                connectionId,
                                connection.kind(),
                                SyncJobType.RECONCILIATION,
                                SyncJobTrigger.SCHEDULED,
                                null),
                        null);
            } else if (sourcesWait(connection, last, now)) {
                requests.request(waitingSources(workspaceId, connectionId, connection.kind()), null);
            }
        } catch (SyncJobConflictException
                | SyncStateConflictException
                | EntityNotFoundException
                | MaintenanceInProgressException changed) {
            // Another server asked first, or the connection cannot sync now.
        } catch (RuntimeException e) {
            log.warn("Sync request failed for connection {}: {}", connectionId, e.toString());
        }
    }

    /** {@code ConnectionSync} asks for the first read, so a new connection waits for the first fire after its start. */
    private boolean schedulePassed(SyncConnections.Active connection, Instant now) {
        Instant last = rows.findLastFullRequest(connection.workspaceId(), connection.connectionId())
                .orElse(connection.since());
        String cron = runner(connection.kind()).schedule();
        Instant next = CronSchedules.nextRun(cron, last.atZone(ZoneId.systemDefault()));
        return next != null && !next.isAfter(now);
    }

    private boolean sourcesWait(SyncConnections.Active connection, @Nullable SyncJob last, Instant now) {
        if (last != null) {
            if (last.isAgain() && last.getStatus() != SyncJobStatus.CANCELLED) return true;
            Instant finishedAt = last.getFinishedAt();
            if (last.getStatus() == SyncJobStatus.FAILED
                    || (finishedAt != null && finishedAt.plus(REST).isAfter(now))) return false;
        }
        return runner(connection.kind()).sourcesWait(new Receiver(connection.workspaceId(), connection.connectionId()));
    }

    private static SyncJobRequest waitingSources(long workspaceId, long connectionId, IntegrationKind kind) {
        return new SyncJobRequest(
                workspaceId, connectionId, kind, SyncJobType.RECONCILIATION, SyncJobTrigger.SYSTEM, null);
    }

    private void wake(IntegrationKind kind) {
        Semaphore available = slots.get(kind);
        if (available == null || !available.tryAcquire()) return;
        try {
            executor.execute(() -> {
                try {
                    work(kind);
                } catch (RuntimeException e) {
                    log.warn("Sync jobs not taken until the next tick: {}", e.toString());
                } finally {
                    available.release();
                }
            });
        } catch (TaskRejectedException busy) {
            available.release();
            // Each thread that works here looks for the next job when it ends one, and the tick covers the others.
        }
    }

    private void work(IntegrationKind kind) {
        // The thread can carry the log context of the request that woke it, which is of another workspace.
        MDC.clear();
        while (jobs.isRunning()) {
            Claim claim = claimNext(kind);
            if (claim == null) return;
            // Another thread takes the next job while this one runs.
            wake(kind);
            SyncJob job = claim.started().job();
            OrganizationJobs.workspace(job.getWorkspaceId())
                    .run(() -> jobs.runClaimed(claim.started(), handle -> read(claim, handle)));
            connections.findActive(Set.of(job.getKind())).stream()
                    .filter(connection -> connection.connectionId() == job.getConnectionId())
                    .forEach(connection -> askIfDue(connection, rows.databaseNow()));
        }
    }

    private void read(Claim claim, SyncExecutionHandle handle) {
        SyncJob job = claim.started().job();
        var runner = runner(job.getKind());
        requests.recheckUnavailableRepositories(job);
        var pass = job.getType() == SyncJobType.BACKFILL
                ? SyncRun.Pass.BACKFILL
                : job.getTrigger() == SyncJobTrigger.SYSTEM ? SyncRun.Pass.WAITING : SyncRun.Pass.FULL;
        schedules.start(runner, claim.source(), claim.started().generation(), pass, handle);
    }

    private @Nullable Claim claimNext(IntegrationKind kind) {
        for (var waiting : rows.findWaiting(new String[] {kind.name()})) {
            // This server can still end the body of a job that it lost.
            if (jobs.runsHere(waiting.getId())) continue;
            try {
                Claim claim = OrganizationJobs.workspace(waiting.getWorkspaceId())
                        .call(() -> Optional.ofNullable(transactions.execute(status -> claim(waiting))))
                        .orElse(null);
                if (claim != null) return claim;
            } catch (SyncStateConflictException | EntityNotFoundException waits) {
                // The workspace, the connection or its provider is paused. The job waits for its end.
            } catch (RuntimeException e) {
                log.warn("Sync job {} not taken: {}", waiting.getId(), e.toString());
            }
        }
        return null;
    }

    private @Nullable Claim claim(SyncRunRepository.Waiting waiting) {
        var source = requests.holdActiveSource(waiting.getWorkspaceId(), waiting.getConnectionId());
        requests.refuseWhilePaused(waiting.getWorkspaceId(), waiting.getConnectionId());
        var started = jobs.claim(waiting.getWorkspaceId(), waiting.getId(), source.generation());
        return started == null ? null : new Claim(started, source.toRef());
    }

    private IntegrationSync<?, ?> runner(IntegrationKind kind) {
        return Objects.requireNonNull(schedules.runners().get(kind));
    }

    private List<String> kinds() {
        return schedules.runners().keySet().stream().map(IntegrationKind::name).toList();
    }
}
