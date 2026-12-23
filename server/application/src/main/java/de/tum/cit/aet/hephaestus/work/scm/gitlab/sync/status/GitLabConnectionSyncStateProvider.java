package de.tum.cit.aet.hephaestus.work.scm.gitlab.sync.status;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionWebhookQueries;
import de.tum.cit.aet.hephaestus.connections.connection.SourceConnections;
import de.tum.cit.aet.hephaestus.connections.provider.RateLimitSnapshot;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabCalls;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.GitLabInitializationService;
import de.tum.cit.aet.hephaestus.work.scm.sync.status.ScmBackfillRollup;
import de.tum.cit.aet.hephaestus.work.scm.sync.status.ScmResourceCountReader;
import de.tum.cit.aet.hephaestus.work.scm.sync.status.ScmResourceCountReader.ScmResourceCounts;
import de.tum.cit.aet.hephaestus.work.spi.BackfillSummary;
import de.tum.cit.aet.hephaestus.work.spi.ConnectionSyncDetails;
import de.tum.cit.aet.hephaestus.work.spi.ConnectionSyncStateProvider;
import de.tum.cit.aet.hephaestus.work.spi.RepoBackfillProgress;
import de.tum.cit.aet.hephaestus.work.spi.SyncResourceState;
import de.tum.cit.aet.hephaestus.work.sync.CronSchedules;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.workspaces.resource.SyncSchedulerProperties;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRepositoryMonitors;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.stereotype.Component;

/** Read-only GitLab sync state built without vendor API calls. */
@Component
@ConditionalOnBean(GitLabInitializationService.class)
public class GitLabConnectionSyncStateProvider implements ConnectionSyncStateProvider {

    private final SourceConnections sources;
    private final ConnectionWebhookQueries hooks;

    private final ObjectProvider<GitLabCalls> gitlab;
    private final SyncSchedulerProperties syncSchedulerProperties;
    private final WorkspaceRepositoryMonitors monitors;
    private final RepositoryRepository repositoryRepository;
    private final ScmResourceCountReader countReader;
    private final Clock clock;

    public GitLabConnectionSyncStateProvider(
            SourceConnections sources,
            ConnectionWebhookQueries hooks,
            ObjectProvider<GitLabCalls> gitlab,
            SyncSchedulerProperties syncSchedulerProperties,
            WorkspaceRepositoryMonitors monitors,
            RepositoryRepository repositoryRepository,
            ScmResourceCountReader countReader,
            Clock clock) {
        this.sources = sources;
        this.hooks = hooks;

        this.gitlab = gitlab;
        this.syncSchedulerProperties = syncSchedulerProperties;
        this.monitors = monitors;
        this.repositoryRepository = repositoryRepository;
        this.countReader = countReader;
        this.clock = clock;
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    @Override
    public ConnectionSyncDetails describe(WorkspaceConnectionRef ref, long connectionId) {
        long workspaceId = ref.workspaceId();
        var source = sources.find(workspaceId, connectionId);
        // A disconnected connection keeps its webhooks until GitLab removed them, and receives nothing.
        var active = source.filter(connection -> connection.state() == ConnectionState.ACTIVE);
        Boolean webhookRegistered = active.map(ignored ->
                        !hooks.find(workspaceId, connectionId).hooks().isEmpty())
                .orElse(null);

        // The limit is counted for the token in use, which only the active connection has.
        GitLabCalls calls = active.isPresent() ? gitlab.getIfAvailable() : null;
        RateLimitSnapshot rateLimit =
                calls == null ? null : calls.limitOf(workspaceId).orElse(null);

        // GitLab's scheduled backfill (GitLabHistoricalBackfillService#runBackfillCycle) writes the same
        // repository_to_monitor high-water-mark / checkpoint columns as GitHub, honors the same
        // hephaestus.sync.backfill.enabled flag, and its runner reports supportsBackfill()=true, so the
        // rollup is computed identically via the shared helper.
        BackfillSummary backfill = ScmBackfillRollup.summarize(
                syncSchedulerProperties.backfill().enabled(),
                monitors.monitors(workspaceId).stream()
                        .map(GitLabConnectionSyncStateProvider::toBackfillProgress)
                        .toList());

        return new ConnectionSyncDetails(
                webhookRegistered,
                CronSchedules.nextRun(syncSchedulerProperties.cron(), clock),
                CronSchedules.interval(syncSchedulerProperties.cron(), clock),
                rateLimit,
                backfill,
                false);
    }

    @Override
    public List<SyncResourceState> resources(WorkspaceConnectionRef ref, long connectionId) {
        long workspaceId = ref.workspaceId();
        List<RepositoryToMonitor> monitored = monitors.monitors(workspaceId);
        if (monitored.isEmpty()) {
            return List.of();
        }

        Map<String, Repository> reposByNameWithOwner =
                repositoryRepository.findAllByWorkspaceMonitors(workspaceId).stream()
                        .collect(Collectors.toMap(Repository::getNameWithOwner, r -> r, (a, b) -> a));

        List<Long> repositoryIds =
                reposByNameWithOwner.values().stream().map(Repository::getId).toList();
        Map<Long, ScmResourceCounts> countsByRepositoryId = countReader.countsByRepositoryId(repositoryIds);

        return monitored.stream()
                .map(monitor -> toResourceState(monitor, reposByNameWithOwner, countsByRepositoryId))
                .toList();
    }

    private SyncResourceState toResourceState(
            RepositoryToMonitor monitor,
            Map<String, Repository> reposByNameWithOwner,
            Map<Long, ScmResourceCounts> countsByRepositoryId) {
        Repository repo = reposByNameWithOwner.get(monitor.getNameWithOwner());
        ScmResourceCounts counts =
                repo == null ? null : countsByRepositoryId.getOrDefault(repo.getId(), ScmResourceCounts.empty());
        Long itemCount = counts == null ? null : counts.headlineItemCount();

        // GitLabRepositorySync's updateSyncTimestamp calls persist per-class watermarks on
        // repository_to_monitor (issues_synced_at / pull_requests_synced_at) on every completed phase,
        // keyed by the same monitor row iterated here.
        Instant issuesSyncedAt = monitor.getIssuesSyncedAt();
        Instant pullRequestsSyncedAt = monitor.getPullRequestsSyncedAt();
        Instant lastSyncedAt = latestNonNull(
                issuesSyncedAt,
                pullRequestsSyncedAt,
                monitor.getRepositorySyncedAt(),
                repo == null ? null : repo.getLastSyncAt());
        String state = lastSyncedAt != null ? SyncResourceState.STATE_SYNCED : SyncResourceState.STATE_PENDING;

        return new SyncResourceState(
                monitor.getId(),
                monitor.getNameWithOwner(),
                monitor.getNameWithOwner(),
                SyncResourceState.Type.REPOSITORY,
                state,
                lastSyncedAt,
                itemCount,
                // Per-class breakdown, each class carrying its own persisted watermark. Issues and pull
                // requests are reported per class rather than collapsed via latestNonNull above, so
                // "pull requests are fresh but issues stalled" stays visible instead of the newest sibling
                // masking the older one.
                counts == null ? List.of() : counts.toSyncResourceCounts(issuesSyncedAt, pullRequestsSyncedAt),
                null,
                monitor.getSyncErrorSummary(),
                null,
                null);
    }

    /** Most recent of the non-null instants, or null if all are null. */
    private static @Nullable Instant latestNonNull(@Nullable Instant... candidates) {
        Instant latest = null;
        for (Instant candidate : candidates) {
            if (candidate != null && (latest == null || candidate.isAfter(latest))) {
                latest = candidate;
            }
        }
        return latest;
    }

    /** Projects a monitored-repository row into the vendor-neutral rollup input for {@link ScmBackfillRollup}. */
    private static RepoBackfillProgress toBackfillProgress(RepositoryToMonitor monitor) {
        return new RepoBackfillProgress(
                monitor.isBackfillInitialized(),
                monitor.isBackfillComplete(),
                monitor.getIssueBackfillHighWaterMark(),
                monitor.getPullRequestBackfillHighWaterMark(),
                monitor.getBackfillRemaining());
    }
}
