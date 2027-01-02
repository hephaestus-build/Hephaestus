package de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.jobs.status;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.ConnectionStatus;
import de.tum.cit.aet.hephaestus.context.connections.contract.RateLimitSnapshot;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.sync.status.ScmBackfillRollup;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.BackfillSummary;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ConnectionSyncDetails;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ConnectionSyncStateProvider;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepoBackfillProgress;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncResourceState;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabCalls;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProject;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.jobs.GitLabInitializationService;
import de.tum.cit.aet.hephaestus.context.sync.CronSchedules;
import de.tum.cit.aet.hephaestus.organizations.workspaces.resource.SyncSchedulerProperties;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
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
    private final Clock clock;

    public GitLabConnectionSyncStateProvider(
            ActiveConnections sources,
            ConnectionStatus connectionStatus,
            GitLabCalls gitlab,
            SyncSchedulerProperties syncSchedulerProperties,
            ConnectedProjectRepository connected,
            Clock clock) {
        this.sources = sources;
        this.connectionStatus = connectionStatus;
        this.gitlab = gitlab;
        this.syncSchedulerProperties = syncSchedulerProperties;
        this.connected = connected;
        this.clock = clock;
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
        return monitored.stream()
                .map(monitor -> toResourceState(monitor, projectsByNativeId.get(monitor.getNativeId())))
                .toList();
    }

    private static SyncResourceState toResourceState(ConnectedProject monitor, @Nullable Project project) {
        Instant lastSyncedAt = latestNonNull(
                monitor.getIssuesSyncedAt(),
                monitor.getMergeRequestsSyncedAt(),
                monitor.getRepositorySyncedAt(),
                project == null ? null : project.getLastSyncAt());
        return new SyncResourceState(SyncResourceState.State.ACTIVE, lastSyncedAt, monitor.getSyncErrorSummary());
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
