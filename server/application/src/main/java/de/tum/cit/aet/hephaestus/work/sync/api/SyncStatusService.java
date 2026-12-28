package de.tum.cit.aet.hephaestus.work.sync.api;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionAccessRestoredEvent;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.SyncConnections;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.spi.ConnectionSyncDetails;
import de.tum.cit.aet.hephaestus.work.spi.ConnectionSyncStateProvider;
import de.tum.cit.aet.hephaestus.work.spi.IntegrationSyncRunner;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryAvailabilityProvider;
import de.tum.cit.aet.hephaestus.work.spi.SyncExecutionHandle;
import de.tum.cit.aet.hephaestus.work.spi.SyncResourceState;
import de.tum.cit.aet.hephaestus.work.sync.SyncJob;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobConflictException;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobRepository;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobRequest;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobService;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobStatus;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobTrigger;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobType;
import de.tum.cit.aet.hephaestus.work.sync.SyncRuns;
import de.tum.cit.aet.hephaestus.work.sync.SyncStateConflictException;
import de.tum.cit.aet.hephaestus.work.sync.activity.ConnectionActivity;
import de.tum.cit.aet.hephaestus.work.sync.activity.ConnectionActivityRepository;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

/** Application service for sync status and manual job control. */
@ConditionalOnServerRole
@Service
public class SyncStatusService {

    private final SyncConnections syncConnections;
    private final RepositoryAvailabilityProvider repositoryAvailabilityProvider;
    private final SyncJobService syncJobService;
    private final SyncRuns syncRuns;
    private final SyncJobRepository syncJobRepository;
    private final ConnectionActivityRepository connectionActivityRepository;
    private final AsyncTaskExecutor taskExecutor;
    private final List<ConnectionSyncStateProvider> providers;
    private final List<IntegrationSyncRunner> runners;

    public SyncStatusService(
            SyncConnections syncConnections,
            SyncJobService syncJobService,
            SyncRuns syncRuns,
            SyncJobRepository syncJobRepository,
            ConnectionActivityRepository connectionActivityRepository,
            @Qualifier("syncJobExecutor") AsyncTaskExecutor taskExecutor,
            List<ConnectionSyncStateProvider> providers,
            List<IntegrationSyncRunner> runners,
            RepositoryAvailabilityProvider repositoryAvailabilityProvider) {
        this.repositoryAvailabilityProvider = repositoryAvailabilityProvider;
        this.syncConnections = syncConnections;
        this.syncJobService = syncJobService;
        this.syncRuns = syncRuns;
        this.syncJobRepository = syncJobRepository;
        this.connectionActivityRepository = connectionActivityRepository;
        this.taskExecutor = taskExecutor;
        this.providers = List.copyOf(providers);
        this.runners = List.copyOf(runners);
    }

    private @Nullable ConnectionSyncStateProvider providerFor(IntegrationKind kind) {
        return resolveSingle(providers, ConnectionSyncStateProvider::kind, kind);
    }

    private @Nullable IntegrationSyncRunner runnerFor(IntegrationKind kind) {
        return resolveSingle(runners, IntegrationSyncRunner::kind, kind);
    }

    private static <T> @Nullable T resolveSingle(
            List<T> beans, Function<T, IntegrationKind> kindOf, IntegrationKind kind) {
        T match = null;
        for (T bean : beans) {
            if (kindOf.apply(bean) == kind) {
                if (match != null) {
                    rejectDuplicate(match, bean);
                }
                match = bean;
            }
        }
        return match;
    }

    private SyncConnections.Source requireSource(long workspaceId, long connectionId) {
        return syncConnections.findForSync(workspaceId, connectionId).orElseThrow();
    }

    public ConnectionSyncStatusDTO getStatus(long workspaceId, long connectionId) {
        var connection = requireSource(workspaceId, connectionId);
        ConnectionSyncStateProvider provider = providerFor(connection.kind());
        WorkspaceConnectionRef ref = connection.toRef();
        // Same predicate triggerSync guards BACKFILL with, so the UI offers the action exactly when the
        // request would be accepted. No runner registered for this kind → no backfill.
        IntegrationSyncRunner runner = runnerFor(connection.kind());
        boolean backfillSupported = runner != null && runner.supportsBackfill();
        ConnectionSyncDetails providerDetails =
                provider == null ? ConnectionSyncDetails.empty() : provider.describe(ref, connectionId);
        Optional<ConnectionActivity> activity =
                connectionActivityRepository.findByWorkspaceIdAndConnectionId(workspaceId, connectionId);
        List<SyncResourceState> resources = provider == null ? List.of() : provider.resources(ref, connectionId);

        Optional<SyncJob> activeJob =
                syncJobRepository.findFirstByWorkspaceIdAndConnectionIdAndStatusInOrderByCreatedAtDesc(
                        workspaceId, connectionId, SyncJobStatus.ACTIVE);
        Optional<SyncJob> lastFinishedJob =
                syncJobRepository.findFirstByWorkspaceIdAndConnectionIdAndStatusInOrderByFinishedAtDesc(
                        workspaceId, connectionId, SyncJobStatus.TERMINAL);
        Optional<SyncJob> lastSuccessfulJob =
                syncJobRepository.findFirstByWorkspaceIdAndConnectionIdAndStatusInOrderByFinishedAtDesc(
                        workspaceId, connectionId, SyncJobStatus.SUCCESSFUL);

        Instant lastSuccessfulSyncAt =
                lastSuccessfulJob.map(SyncJob::getFinishedAt).orElse(null);
        Instant now = Instant.now();
        long erroredResources =
                resources.stream().filter(r -> r.lastError() != null).count();
        ResourceCountsDTO resourceCounts = rollUp(resources, erroredResources, providerDetails.syncInterval(), now);
        boolean needsAttention =
                providerDetails.vendorHealthDegraded() || syncConnections.hasProblem(workspaceId, connectionId);
        ConnectionHealth health = deriveHealth(connection.state(), lastFinishedJob, erroredResources, needsAttention);

        return new ConnectionSyncStatusDTO(
                connectionId,
                connection.kind(),
                connection.state(),
                health,
                lastSuccessfulSyncAt,
                SyncFreshness.of(lastSuccessfulSyncAt, providerDetails.syncInterval(), now),
                activeJob.map(SyncJobDTO::from).orElse(null),
                lastFinishedJob.map(SyncJobDTO::from).orElse(null),
                providerDetails.nextScheduledSyncAt(),
                providerDetails.webhookRegistered(),
                activity.map(ConnectionActivity::getLastEventAt).orElse(null),
                providerDetails.rateLimit() == null ? null : RateLimitSnapshotDTO.from(providerDetails.rateLimit()),
                backfillSupported,
                providerDetails.backfill() == null ? null : BackfillSummaryDTO.from(providerDetails.backfill()),
                resources.stream()
                        .filter(resource -> resource.lastSyncedAt() != null)
                        .max(Comparator.comparing(
                                        SyncResourceState::lastSyncedAt,
                                        Comparator.nullsFirst(Comparator.naturalOrder()))
                                .thenComparing(SyncResourceState::id))
                        .map(resource -> SyncResourceStateDTO.from(resource, providerDetails.syncInterval(), now))
                        .orElse(null),
                syncJobRepository
                        .successfulDays(
                                workspaceId,
                                connectionId,
                                now.truncatedTo(ChronoUnit.DAYS).minus(6, ChronoUnit.DAYS))
                        .stream()
                        .map(row -> new ConnectionSyncStatusDTO.SyncDay(row.getDay(), row.getAmount()))
                        .toList(),
                resourceCounts);
    }

    /**
     * The overview's honest headline. Note the three subsets overlap (an errored resource is usually
     * also stale) — they are counted independently and must not be summed into "total".
     */
    private static ResourceCountsDTO rollUp(
            List<SyncResourceState> resources, long erroredResources, @Nullable Duration syncInterval, Instant now) {
        long pending = resources.stream().filter(r -> r.lastSyncedAt() == null).count();

        long stale = resources.stream()
                .filter(r ->
                        SyncFreshness.of(r.lastSyncedAt(), syncInterval, now).missedARun())
                .count();

        return new ResourceCountsDTO((long) resources.size(), erroredResources, pending, stale);
    }

    public boolean isSyncing(long workspaceId) {
        return syncJobRepository.existsByWorkspaceIdAndStatusIn(workspaceId, SyncJobStatus.ACTIVE);
    }

    public List<SyncResourceStateDTO> getResources(Long workspaceId, long connectionId) {
        var connection = requireSource(workspaceId, connectionId);
        ConnectionSyncStateProvider provider = providerFor(connection.kind());
        if (provider == null) {
            return List.of();
        }
        Duration interval = provider.describe(connection.toRef(), connectionId).syncInterval();
        Instant now = Instant.now();
        return provider.resources(connection.toRef(), connectionId).stream()
                .map(resource -> SyncResourceStateDTO.from(resource, interval, now))
                .toList();
    }

    public Page<SyncJobDTO> getJobs(Long workspaceId, long connectionId, Pageable pageable) {
        requireSource(workspaceId, connectionId);
        return syncJobRepository
                .findByConnectionIdAndWorkspaceId(connectionId, workspaceId, pageable)
                .map(SyncJobDTO::from);
    }

    public record TriggerOutcome(SyncJobDTO job, boolean created) {}

    /**
     * Trigger a manual sync. Creates the job row synchronously (so a duplicate-active conflict can be
     * answered immediately). {@link SyncRuns} starts it if it continues the jobs of this kind. Otherwise this dispatches
     * the runner body on the dedicated no-queue sync executor.
     *
     * @throws SyncStateConflictException if the connection is not ACTIVE (409)
     * @throws SyncNotSupportedException  if no runner is registered for this kind, or the kind's runner
     *                                     doesn't support {@code BACKFILL} (409)
     */
    public TriggerOutcome triggerSync(
            long workspaceId, long connectionId, SyncJobType type, @Nullable Long triggeredByAccountId) {
        var connection = requireSource(workspaceId, connectionId);
        if (connection.state() != ConnectionState.ACTIVE) {
            throw new SyncStateConflictException("Cannot trigger a sync. Connection " + connectionId
                    + " is not ACTIVE. Its state is "
                    + connection.state()
                    + ".");
        }
        // Only RECONCILIATION and BACKFILL are client-triggerable. INITIAL is lifecycle-owned: it runs
        // once when a Connection goes ACTIVE and deliberately skips the deletion sweep (a mirror being
        // populated has nothing stale in it). A manual INITIAL on a mature connection would run a full
        // sync that silently omits the sweep AND record a bogus INITIAL/MANUAL job row, so reject it —
        // as an allowlist, so any future non-client type is rejected by default rather than by omission.
        if (type != SyncJobType.RECONCILIATION && type != SyncJobType.BACKFILL) {
            throw new SyncStateConflictException(
                    "Cannot trigger a " + type + " sync. A client can trigger only RECONCILIATION and BACKFILL syncs.");
        }

        IntegrationSyncRunner runner = runnerFor(connection.kind());
        if (runner == null || (type == SyncJobType.BACKFILL && !runner.supportsBackfill())) {
            throw new SyncNotSupportedException(connection.kind());
        }

        try {
            SyncJob job = start(connection, runner, type, SyncJobTrigger.MANUAL, triggeredByAccountId);
            return new TriggerOutcome(SyncJobDTO.from(job), true);
        } catch (SyncJobConflictException e) {
            // Absorb only a same-type duplicate (idempotent double-click). A different type in flight is a
            // genuine conflict — silently returning the running job would drop the caller's request.
            if (e.activeJob().getType() != type) {
                SyncJob active = e.activeJob();
                throw new SyncStateConflictException(
                        "Cannot start a " + type
                                + " sync. A "
                                + active.getType()
                                + " sync already runs for connection "
                                + connectionId
                                + ".",
                        e);
            }
            return new TriggerOutcome(SyncJobDTO.from(e.activeJob()), false);
        }
    }

    /**
     * Stores the read that the event asks for, if {@link SyncRuns} continues the jobs of this kind. Otherwise the read
     * runs here, on the monitoring executor, and the publication waits for the job.
     *
     * @throws TaskRejectedException if the job ended before its sync ran, so the publication stays open
     */
    void syncAfterConnection(ConnectionAccessRestoredEvent event) {
        if (event.readAfter() == null) return;
        // A channel starts at its consent announcement. Connecting the workspace gives no such consent.
        if (event.initial() && event.kind().family() == IntegrationFamily.MESSAGING) return;
        var runner = runnerFor(event.kind());
        if (runner == null) return;
        var source = syncConnections
                .findForSync(event.workspaceId(), event.connectionId())
                .orElse(null);
        if (source == null || source.generation() != event.generation()) return;
        var type = event.initial() ? SyncJobType.INITIAL : SyncJobType.RECONCILIATION;
        var request = new SyncJobRequest(
                event.workspaceId(), event.connectionId(), event.kind(), type, SyncJobTrigger.LIFECYCLE, null);
        if (syncRuns.continues(event.kind())) {
            syncRuns.request(request, event);
            return;
        }
        var started = syncJobService.beginJob(request, event).orElse(null);
        if (started == null) return;
        if (!syncJobService.executeBody(started, handle -> run(source.toRef(), runner, type, handle))) {
            throw new TaskRejectedException("The server could not run the sync of connection " + event.connectionId());
        }
    }

    private void run(
            WorkspaceConnectionRef ref, IntegrationSyncRunner runner, SyncJobType type, SyncExecutionHandle handle) {
        if (type == SyncJobType.RECONCILIATION && ref.family() == IntegrationFamily.SCM) {
            repositoryAvailabilityProvider.recheckUnavailableRepositories(ref.workspaceId());
        }
        if (type == SyncJobType.BACKFILL) runner.backfill(ref, handle);
        else runner.reconcile(ref, handle, type);
    }

    private SyncJob start(
            SyncConnections.Source connection,
            IntegrationSyncRunner runner,
            SyncJobType type,
            SyncJobTrigger trigger,
            @Nullable Long triggeredByAccountId) {
        WorkspaceConnectionRef ref = connection.toRef();
        var request = new SyncJobRequest(
                ref.workspaceId(), ref.connectionId(), connection.kind(), type, trigger, triggeredByAccountId);
        if (syncRuns.continues(connection.kind()))
            return syncRuns.request(request, null).orElseThrow();
        SyncJobService.Started started = syncJobService.beginJob(request);
        try {
            taskExecutor.execute(() -> syncJobService.executeBody(started, handle -> run(ref, runner, type, handle)));
        } catch (TaskRejectedException e) {
            // The row was created but no body will run — finalize it so it doesn't hold the slot.
            syncJobService.failStarted(started, "The server is busy and could not start the sync.");
            throw e;
        }
        return started.job();
    }

    /**
     * @throws EntityNotFoundException     if the job doesn't exist in this workspace, or belongs to a
     *                                     different connection than the path's {@code connectionId}
     * @throws SyncStateConflictException if the job is already terminal (409)
     */
    public SyncJobDTO cancelJob(long workspaceId, long connectionId, long jobId) {
        // Validate the (workspace, connection) scope BEFORE mutating anything — a job id that exists
        // but belongs to a different connection must 404, not have its cancel flag flipped first.
        if (syncJobRepository
                .findByIdAndWorkspaceId(jobId, workspaceId)
                .filter(j -> j.getConnectionId() == connectionId)
                .isEmpty()) throw new EntityNotFoundException("SyncJob", jobId);

        syncJobService.requestCancel(workspaceId, jobId);

        SyncJob job = syncJobRepository
                .findByIdAndWorkspaceId(jobId, workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("SyncJob", jobId));
        return SyncJobDTO.from(job);
    }

    /**
     * Connection health derivation: DISCONNECTED maps directly;
     * ACTIVE folds in the last finished job's outcome, errored resources, and what needs attention. Every connection
     * problem degrades and none fails: a failure is the outcome of a job, and a job can still succeed beside each one.
     */
    private static ConnectionHealth deriveHealth(
            ConnectionState state, Optional<SyncJob> lastFinishedJob, long erroredResources, boolean needsAttention) {
        return switch (state) {
            case DISCONNECTED -> ConnectionHealth.DISCONNECTED;
            case ACTIVE -> {
                if (lastFinishedJob
                        .map(SyncJob::getStatus)
                        .filter(s -> s == SyncJobStatus.FAILED)
                        .isPresent()) {
                    yield ConnectionHealth.FAILED;
                }
                boolean warningsJob = lastFinishedJob
                        .map(SyncJob::getStatus)
                        .filter(s -> s == SyncJobStatus.SUCCEEDED_WITH_WARNINGS)
                        .isPresent();
                if (erroredResources > 0 || warningsJob || needsAttention) {
                    yield ConnectionHealth.DEGRADED;
                }
                yield ConnectionHealth.HEALTHY;
            }
        };
    }

    private static void rejectDuplicate(Object a, Object b) {
        throw new IllegalStateException("Duplicate registration for the same IntegrationKind: " + a + " vs " + b);
    }
}
