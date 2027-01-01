package de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.jobs.status;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.ConnectionStatus;
import de.tum.cit.aet.hephaestus.context.connections.contract.RateLimitSnapshot;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.sync.status.ScmBackfillRollup;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.sync.status.ScmResourceCounts;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.BackfillSummary;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ConnectionSyncDetails;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ConnectionSyncStateProvider;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepoBackfillProgress;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncResourceState;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabCalls;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProject;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabInitializationService;
import de.tum.cit.aet.hephaestus.context.sync.CronSchedules;
import de.tum.cit.aet.hephaestus.organizations.workspaces.resource.SyncSchedulerProperties;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.stereotype.Component;

/** Read-only GitLab sync state built without vendor API calls. */
@Component
@ConditionalOnBean(GitLabInitializationService.class)
public class GitLabConnectionSyncStateProvider implements ConnectionSyncStateProvider {

    private final ActiveConnections sources;
    private final ConnectionStatus connectionStatus;

    private final GitLabCalls gitlab;
    private final SyncSchedulerProperties syncSchedulerProperties;
    private final ConnectedProjectRepository connected;
    private final ProjectCountsRepository counts;
    private final Clock clock;

    public GitLabConnectionSyncStateProvider(
            ActiveConnections sources,
            ConnectionStatus connectionStatus,
            GitLabCalls gitlab,
            SyncSchedulerProperties syncSchedulerProperties,
            ConnectedProjectRepository connected,
            ProjectCountsRepository counts,
            Clock clock) {
        this.sources = sources;
        this.connectionStatus = connectionStatus;
        this.gitlab = gitlab;
        this.syncSchedulerProperties = syncSchedulerProperties;
        this.connected = connected;
        this.counts = counts;
        this.clock = clock;
    }

    @Override
    public Optional<ItemKind> monitoredKind() {
        return Optional.of(ScmItemEvents.PROJECT);
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    @Override
    public @Nullable Duration syncInterval() {
        return CronSchedules.interval(syncSchedulerProperties.cron(), clock);
    }

    @Override
    public ConnectionSyncDetails describe(WorkspaceConnectionRef ref, long connectionId) {
        long workspaceId = ref.workspaceId();
        // A disconnected connection keeps its webhooks until GitLab removed them, and receives nothing.
        var active =
                sources.findActive(workspaceId, connectionId).filter(source -> source.connectionId() == connectionId);
        Boolean webhookRegistered = active.map(ignored -> connectionStatus.hasWebhook(workspaceId, connectionId))
                .orElse(null);

        // The limit is counted for the token in use, which only the active connection has.
        RateLimitSnapshot rateLimit =
                active.isPresent() ? gitlab.limitOf(workspaceId, connectionId).orElse(null) : null;

        // GitLab's scheduled backfill (GitLabHistoricalBackfillService#runBackfillCycle) writes the same
        // connected_project high-water-mark / checkpoint columns as GitHub, honors the same
        // hephaestus.sync.backfill.enabled flag, and its runner reports supportsBackfill()=true, so the
        // rollup is computed identically via the shared helper.
        BackfillSummary backfill = ScmBackfillRollup.summarize(
                syncSchedulerProperties.backfill().enabled(),
                connected.findAllByWorkspaceIdAndConnectionId(workspaceId, connectionId).stream()
                        .map(GitLabConnectionSyncStateProvider::toBackfillProgress)
                        .toList());

        return new ConnectionSyncDetails(
                webhookRegistered,
                CronSchedules.nextRun(syncSchedulerProperties.cron(), clock),
                syncInterval(),
                rateLimit,
                backfill,
                false);
    }

    @Override
    public List<SyncResourceState> resources(WorkspaceConnectionRef ref, long connectionId) {
        long workspaceId = ref.workspaceId();
        List<ConnectedProject> monitored = connected.findAllByWorkspaceIdAndConnectionId(workspaceId, connectionId);
        if (monitored.isEmpty()) {
            return List.of();
        }

        Map<Long, Project> projectsByNativeId = connected.findProjects(workspaceId, connectionId).stream()
                .collect(Collectors.toMap(Project::getNativeId, project -> project));
        Long[] projectIds =
                projectsByNativeId.values().stream().map(Project::getId).toArray(Long[]::new);
        Map<Long, ScmResourceCounts> countsByRepositoryId = counts.count(projectIds).stream()
                .collect(Collectors.toMap(
                        ProjectCountsRepository.Stored::projectId,
                        stored -> new ScmResourceCounts(
                                stored.issues(),
                                stored.requests(),
                                stored.comments(),
                                stored.reviews(),
                                stored.diffComments(),
                                stored.commits())));

        return monitored.stream()
                .map(monitor -> toResourceState(monitor, projectsByNativeId, countsByRepositoryId))
                .toList();
    }

    private SyncResourceState toResourceState(
            ConnectedProject monitor,
            Map<Long, Project> projectsByNativeId,
            Map<Long, ScmResourceCounts> countsByRepositoryId) {
        Project repo = projectsByNativeId.get(monitor.getNativeId());
        ScmResourceCounts counts =
                repo == null ? null : countsByRepositoryId.getOrDefault(repo.getId(), ScmResourceCounts.empty());
        Long itemCount = counts == null ? null : counts.headlineItemCount();

        // GitLabRepositorySync's updateSyncTimestamp calls persist per-class watermarks on
        // connected_project (issues_synced_at / merge_requests_synced_at) on every completed phase,
        // keyed by the same monitor row iterated here.
        Instant issuesSyncedAt = monitor.getIssuesSyncedAt();
        Instant pullRequestsSyncedAt = monitor.getMergeRequestsSyncedAt();
        Instant lastSyncedAt = latestNonNull(
                issuesSyncedAt,
                pullRequestsSyncedAt,
                monitor.getRepositorySyncedAt(),
                repo == null ? null : repo.getLastSyncAt());
        String state = lastSyncedAt != null ? SyncResourceState.STATE_SYNCED : SyncResourceState.STATE_PENDING;

        return new SyncResourceState(
                Long.toString(monitor.getId()),
                monitor.getPathWithNamespace(),
                monitor.getPathWithNamespace(),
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
    private static RepoBackfillProgress toBackfillProgress(ConnectedProject monitor) {
        return new RepoBackfillProgress(
                monitor.isBackfillInitialized(),
                monitor.isBackfillComplete(),
                monitor.getIssueBackfillHighWaterMark(),
                monitor.getMergeRequestBackfillHighWaterMark(),
                monitor.getBackfillRemaining());
    }
}
