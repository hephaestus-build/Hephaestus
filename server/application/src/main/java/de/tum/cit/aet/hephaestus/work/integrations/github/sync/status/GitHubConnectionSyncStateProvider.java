package de.tum.cit.aet.hephaestus.work.integrations.github.sync.status;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnections;
import de.tum.cit.aet.hephaestus.connections.integrations.AuthMode;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.integrations.github.GitHubCalls;
import de.tum.cit.aet.hephaestus.work.integrations.github.repository.Repository;
import de.tum.cit.aet.hephaestus.work.integrations.github.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.integrations.github.sync.backfill.GitHubHistoricalBackfillService.BackfillProgress;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.sync.status.ScmBackfillRollup;
import de.tum.cit.aet.hephaestus.work.scm.sync.status.ScmResourceCountReader;
import de.tum.cit.aet.hephaestus.work.scm.sync.status.ScmResourceCountReader.ScmResourceCounts;
import de.tum.cit.aet.hephaestus.work.spi.ConnectionSyncDetails;
import de.tum.cit.aet.hephaestus.work.spi.ConnectionSyncStateProvider;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.RepoBackfillProgress;
import de.tum.cit.aet.hephaestus.work.spi.SyncResourceState;
import de.tum.cit.aet.hephaestus.work.spi.WorkspaceRepositoryMonitors;
import de.tum.cit.aet.hephaestus.work.sync.CronSchedules;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.workspaces.resource.SyncSchedulerProperties;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * GitHub {@link ConnectionSyncStateProvider}: connection-level sync snapshot and per-repository
 * resource rows for the sync-observability read model.
 *
 * <p>Both {@link #describe} and {@link #resources} are O(DB + in-memory) only — no live GitHub API
 * call — per the SPI contract: the overview page renders every connected integration on one load.
 */
@Component
public class GitHubConnectionSyncStateProvider implements ConnectionSyncStateProvider {

    private final ActiveConnections sources;
    private final RecordedConnections recorded;
    private final GitHubCalls gitHub;
    private final SyncSchedulerProperties syncSchedulerProperties;
    private final WorkspaceRepositoryMonitors monitors;
    private final RepositoryRepository repositoryRepository;
    private final ScmResourceCountReader countReader;
    private final Clock clock;

    public GitHubConnectionSyncStateProvider(
            ActiveConnections sources,
            RecordedConnections recorded,
            GitHubCalls gitHub,
            SyncSchedulerProperties syncSchedulerProperties,
            WorkspaceRepositoryMonitors monitors,
            RepositoryRepository repositoryRepository,
            ScmResourceCountReader countReader,
            Clock clock) {
        this.sources = sources;
        this.recorded = recorded;
        this.gitHub = gitHub;
        this.syncSchedulerProperties = syncSchedulerProperties;
        this.monitors = monitors;
        this.repositoryRepository = repositoryRepository;
        this.countReader = countReader;
        this.clock = clock;
    }

    @Override
    public Optional<ItemKind> monitoredKind() {
        return Optional.of(ScmItemEvents.REPOSITORY);
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITHUB;
    }

    @Override
    public @Nullable Duration syncInterval() {
        return CronSchedules.interval(syncSchedulerProperties.cron(), clock);
    }

    @Override
    public ConnectionSyncDetails describe(WorkspaceConnectionRef ref, long connectionId) {
        long workspaceId = ref.workspaceId();
        // GitHub registers the webhook with the installation. A person can register one for a token connection, and
        // Hephaestus does not hear of it.
        Boolean webhookRegistered = recorded.find(workspaceId, connectionId)
                        .filter(source -> source.authMode() == AuthMode.INSTALLATION_APP)
                        .isPresent()
                ? Boolean.TRUE
                : null;
        boolean vendorHealthDegraded = sources.findActive(workspaceId, connectionId)
                .filter(source -> source.connectionId() == connectionId)
                .filter(source -> source.has(ConnectionProblemType.PROVIDER_SUSPENDED))
                .isPresent();

        return new ConnectionSyncDetails(
                webhookRegistered,
                CronSchedules.nextRun(syncSchedulerProperties.cron(), clock),
                syncInterval(),
                gitHub.limitOf(workspaceId, connectionId).orElse(null),
                ScmBackfillRollup.summarize(
                        syncSchedulerProperties.backfill().enabled(),
                        monitors.monitors(workspaceId).stream()
                                .filter(m -> m.getConnectionId() == connectionId)
                                .map(GitHubConnectionSyncStateProvider::toBackfillProgress)
                                .toList()),
                vendorHealthDegraded);
    }

    @Override
    public List<SyncResourceState> resources(WorkspaceConnectionRef ref, long connectionId) {
        long workspaceId = ref.workspaceId();
        List<RepositoryToMonitor> monitored = monitors.monitors(workspaceId).stream()
                .filter(m -> m.getConnectionId() == connectionId)
                .toList();
        if (monitored.isEmpty()) {
            return List.of();
        }

        // Batch-resolve nameWithOwner -> local Repository id in one query, then one fixed set of
        // grouped per-entity-class count queries — avoids an N+1 per monitored repository.
        Map<String, Long> repositoryIdByName =
                repositoryRepository.findMonitoredOnConnection(workspaceId, connectionId).stream()
                        .collect(Collectors.toMap(Repository::getNameWithOwner, Repository::getId, (a, b) -> a));

        Map<Long, ScmResourceCounts> countsByRepositoryId =
                countReader.countsByRepositoryId(repositoryIdByName.values());

        return monitored.stream()
                .map(monitor -> toResourceState(monitor, repositoryIdByName, countsByRepositoryId))
                .toList();
    }

    private SyncResourceState toResourceState(
            RepositoryToMonitor monitor,
            Map<String, Long> repositoryIdByName,
            Map<Long, ScmResourceCounts> countsByRepositoryId) {
        Long repositoryId = repositoryIdByName.get(monitor.getNameWithOwner());
        // A monitor with no local Repository row has never synced anything — distinct from one that
        // synced zero items, so the headline stays null (unknown) rather than claiming 0.
        ScmResourceCounts counts = repositoryId == null ? null : countsByRepositoryId.get(repositoryId);
        Long itemCount = counts == null ? null : counts.headlineItemCount();

        Instant lastSyncedAt = latestNonNull(
                monitor.getIssuesSyncedAt(),
                monitor.getPullRequestsSyncedAt(),
                monitor.getRecentSyncError() == null ? monitor.getRepositorySyncedAt() : null);
        String state = monitor.getIssuesSyncedAt() == null || monitor.getPullRequestsSyncedAt() == null
                ? SyncResourceState.STATE_PENDING
                : SyncResourceState.STATE_SYNCED;

        int backfillTotal =
                (monitor.getIssueBackfillHighWaterMark() != null ? monitor.getIssueBackfillHighWaterMark() : 0)
                        + (monitor.getPullRequestBackfillHighWaterMark() != null
                                ? monitor.getPullRequestBackfillHighWaterMark()
                                : 0);
        Integer backfillPercent = BackfillProgress.percentComplete(
                monitor.isBackfillInitialized(), monitor.getBackfillRemaining(), backfillTotal);

        return new SyncResourceState(
                monitor.getId(),
                monitor.getNameWithOwner(),
                monitor.getNameWithOwner(),
                SyncResourceState.Type.REPOSITORY,
                state,
                lastSyncedAt,
                itemCount,
                // Per-class breakdown (issues, pull requests), each carrying its own watermark, rather than
                // collapsed into lastSyncedAt above — collapsing would hide "pull requests are fresh but
                // issues stopped four days ago" since the newest sibling wins.
                counts == null
                        ? List.of()
                        : counts.toSyncResourceCounts(monitor.getIssuesSyncedAt(), monitor.getPullRequestsSyncedAt()),
                // upstreamCount: would require a live vendor call — the SPI forbids that in resources().
                null,
                monitor.getSyncErrorSummary(),
                // backfillCompletedThrough: GitHub's backfill horizon is issue/PR-NUMBER based
                // (highWaterMark/checkpoint), not date-based — no per-item timestamp to report here
                // without an extra vendor call.
                null,
                backfillPercent);
    }

    private static @Nullable Instant latestNonNull(@Nullable Instant... candidates) {
        Instant latest = null;
        for (Instant candidate : candidates) {
            if (candidate != null && (latest == null || candidate.isAfter(latest))) {
                latest = candidate;
            }
        }
        return latest;
    }

    /** Projects a monitored-repository row into {@link ScmBackfillRollup}'s vendor-neutral input. */
    private static RepoBackfillProgress toBackfillProgress(RepositoryToMonitor monitor) {
        return new RepoBackfillProgress(
                monitor.isBackfillInitialized(),
                monitor.isBackfillComplete(),
                monitor.getIssueBackfillHighWaterMark(),
                monitor.getPullRequestBackfillHighWaterMark(),
                monitor.getBackfillRemaining());
    }
}
