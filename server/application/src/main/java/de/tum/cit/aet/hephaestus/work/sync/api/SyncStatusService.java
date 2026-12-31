package de.tum.cit.aet.hephaestus.work.sync.api;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionAccessRestoredEvent;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.SyncConnections;
import de.tum.cit.aet.hephaestus.connections.contract.ConnectionProgress;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.registry.WorkReferences;
import de.tum.cit.aet.hephaestus.work.spi.ConnectionSyncDetails;
import de.tum.cit.aet.hephaestus.work.spi.ConnectionSyncStateProvider;
import de.tum.cit.aet.hephaestus.work.spi.IntegrationSyncRunner;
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
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

/** Application service for sync status and manual job control. */
@ConditionalOnServerRole
@Service
public class SyncStatusService implements ConnectionProgress {

    private final SyncConnections syncConnections;
    private final WorkReferences words;
    private final SyncJobService syncJobService;
    private final SyncRuns syncRuns;
    private final SyncJobRepository syncJobRepository;
    private final ConnectionActivityRepository connectionActivityRepository;
    private final List<ConnectionSyncStateProvider> providers;
    private final List<IntegrationSyncRunner> runners;

    public SyncStatusService(
            SyncConnections syncConnections,
            SyncJobService syncJobService,
            SyncRuns syncRuns,
            SyncJobRepository syncJobRepository,
            ConnectionActivityRepository connectionActivityRepository,
            List<ConnectionSyncStateProvider> providers,
            List<IntegrationSyncRunner> runners,
            WorkReferences words) {
        this.words = words;
        this.syncConnections = syncConnections;
        this.syncJobService = syncJobService;
        this.syncRuns = syncRuns;
        this.syncJobRepository = syncJobRepository;
        this.connectionActivityRepository = connectionActivityRepository;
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
            if (kindOf.apply(bean).equals(kind)) {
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
        ResourceCountsDTO resourceCounts = rollUp(resources, providerDetails.syncInterval(), now);
        long erroredResources = resourceCounts.errored();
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
                resourceCounts,
                ProviderReference.Origin.connection(connectionId, connection.kind(), connection.origin())
                        .tool(null, connection.state() == ConnectionState.DISCONNECTED));
    }

    @Override
    public Map<Long, Progress> of(long workspaceId, List<Source> connections) {
        if (connections.isEmpty()) return Map.of();
        var active = syncJobRepository.findByWorkspaceIdAndStatusIn(workspaceId, SyncJobStatus.ACTIVE).stream()
                .collect(Collectors.toMap(SyncJob::getConnectionId, Function.identity()));
        var lastSuccessful = syncJobRepository.findLastFinished(workspaceId, SyncJobStatus.SUCCESSFUL).stream()
                .collect(Collectors.toMap(
                        SyncJobRepository.LastFinished::getConnectionId,
                        SyncJobRepository.LastFinished::getFinishedAt));
        Instant now = Instant.now();
        var answers = new HashMap<Long, Progress>();
        for (var source : connections) {
            var ref = new WorkspaceConnectionRef(
                    IntegrationKind.fromName(source.kind()),
                    workspaceId,
                    source.providerAccountId(),
                    source.connectionId());
            var provider = providerFor(ref.kind());
            var counts = provider == null
                    ? new ResourceCountsDTO(0L, 0L, 0L, 0L)
                    : rollUp(provider.resources(ref, ref.connectionId()), provider.syncInterval(), now);
            var job = active.get(ref.connectionId());
            answers.put(
                    ref.connectionId(),
                    new Progress(
                            lastSuccessful.get(ref.connectionId()),
                            new Included(counts.total(), counts.errored(), counts.pending(), counts.stale()),
                            job == null ? null : activeJob(job)));
        }
        return answers;
    }

    /**
     * How current the data of a tool is, over the connections that one reader can read.
     *
     * @param updatedAt when the last update that reached its end did so. The oldest one of the connections counts, so
     *     that the answer never says that the data is newer than it is. Null while one of them has none
     * @param importing whether an update of one of them runs or waits to run
     * @param late whether one of them missed an update by the schedule of the tool. Before its first update, the time
     *     counts from when that update was asked for. Never for a tool without a regular schedule
     */
    public record Freshness(@Nullable Instant updatedAt, boolean importing, boolean late) {}

    /** One answer for each tool that has a connection here. It reads the jobs only, and no connection or token. */
    public Map<IntegrationKind, Freshness> freshness(long workspaceId, Map<IntegrationKind, Set<Long>> connections) {
        if (connections.values().stream().allMatch(Set::isEmpty)) return Map.of();
        var importing = syncJobRepository.findByWorkspaceIdAndStatusIn(workspaceId, SyncJobStatus.ACTIVE).stream()
                .map(SyncJob::getConnectionId)
                .collect(Collectors.toSet());
        var updated = syncJobRepository.findLastFinished(workspaceId, SyncJobStatus.SUCCESSFUL).stream()
                .collect(Collectors.toMap(
                        SyncJobRepository.LastFinished::getConnectionId,
                        SyncJobRepository.LastFinished::getFinishedAt));
        var asked = syncJobRepository.findFirstAsked(workspaceId).stream()
                .collect(Collectors.toMap(
                        SyncJobRepository.FirstAsked::getConnectionId, SyncJobRepository.FirstAsked::getCreatedAt));
        Instant now = Instant.now();
        var answers = new HashMap<IntegrationKind, Freshness>();
        connections.forEach((kind, ids) -> {
            if (ids.isEmpty()) return;
            var provider = providerFor(kind);
            Duration interval = provider == null ? null : provider.syncInterval();
            Instant oldest = ids.stream().allMatch(updated::containsKey)
                    ? ids.stream()
                            .map(updated::get)
                            .min(Comparator.naturalOrder())
                            .orElseThrow()
                    : null;
            boolean late = ids.stream()
                    .anyMatch(id -> SyncFreshness.of(updated.getOrDefault(id, asked.get(id)), interval, now)
                            .missedARun());
            answers.put(kind, new Freshness(oldest, ids.stream().anyMatch(importing::contains), late));
        });
        return answers;
    }

    private static ActiveJob activeJob(SyncJob job) {
        var progress = SyncJobProgressDTO.from(job.getProgress());
        return new ActiveJob(
                job.getId(),
                switch (job.getType()) {
                    case INITIAL -> Work.INITIAL;
                    case RECONCILIATION -> Work.RECONCILIATION;
                    case BACKFILL -> Work.BACKFILL;
                },
                job.getStatus() == SyncJobStatus.RUNNING,
                job.getStartedAt(),
                job.getItemsProcessed(),
                job.getItemsTotal(),
                progress == null ? null : progress.currentStep());
    }

    /**
     * The overview's honest headline. Note the three subsets overlap (an errored resource is usually
     * also stale) — they are counted independently and must not be summed into "total".
     */
    private static ResourceCountsDTO rollUp(
            List<SyncResourceState> resources, @Nullable Duration syncInterval, Instant now) {
        long erroredResources =
                resources.stream().filter(r -> r.lastError() != null).count();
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
        var origin = ProviderReference.Origin.connection(connectionId, connection.kind(), connection.origin());
        var repository = provider.monitoredKind().map(kind -> words.noun(connection.kind(), kind));
        return provider.resources(connection.toRef(), connectionId).stream()
                .map(resource -> SyncResourceStateDTO.from(resource, interval, now, origin, repository))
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
     * answered immediately). A server takes the job when a worker is free.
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
            var request = new SyncJobRequest(
                    workspaceId, connectionId, connection.kind(), type, SyncJobTrigger.MANUAL, triggeredByAccountId);
            SyncJob job = syncRuns.request(request, null).orElseThrow();
            return new TriggerOutcome(SyncJobDTO.from(job), true);
        } catch (SyncJobConflictException e) {
            if (e.activeJob().getTrigger() == SyncJobTrigger.SYSTEM) {
                throw new SyncStateConflictException("Try again when the sync for new sources finishes.", e);
            }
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

    /** The publication is answered once the request is stored. */
    void syncAfterConnection(ConnectionAccessRestoredEvent event) {
        if (event.readAfter() == null) return;
        var runner = runnerFor(event.kind());
        if (runner == null) return;
        // A replay carries only the key. The installed runner declares its family.
        var kind = runner.kind();
        // A channel starts at its consent announcement. Connecting the workspace gives no such consent.
        if (event.initial() && kind.family() == IntegrationFamily.MESSAGING) return;
        var source = syncConnections
                .findForSync(event.workspaceId(), event.connectionId())
                .orElse(null);
        if (source == null || source.generation() != event.generation()) return;
        var type = event.initial() ? SyncJobType.INITIAL : SyncJobType.RECONCILIATION;
        var request = new SyncJobRequest(
                event.workspaceId(), event.connectionId(), kind, type, SyncJobTrigger.LIFECYCLE, null);
        syncRuns.request(request, event);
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
