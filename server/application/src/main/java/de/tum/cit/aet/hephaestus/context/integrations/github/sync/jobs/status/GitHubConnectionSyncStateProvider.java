package de.tum.cit.aet.hephaestus.context.integrations.github.sync.jobs.status;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.context.connections.connection.RecordedConnections;
import de.tum.cit.aet.hephaestus.context.connections.integrations.AuthMode;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.sync.status.ScmBackfillRollup;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ConnectionSyncDetails;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ConnectionSyncStateProvider;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepoBackfillProgress;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncResourceState;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubCalls;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepositoryRepository;
import de.tum.cit.aet.hephaestus.context.sync.CronSchedules;
import de.tum.cit.aet.hephaestus.organizations.workspaces.resource.SyncSchedulerProperties;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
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
    private final ConnectedRepositoryRepository connected;
    private final Clock clock;

    public GitHubConnectionSyncStateProvider(
            ActiveConnections sources,
            RecordedConnections recorded,
            GitHubCalls gitHub,
            SyncSchedulerProperties syncSchedulerProperties,
            ConnectedRepositoryRepository connected,
            Clock clock) {
        this.sources = sources;
        this.recorded = recorded;
        this.gitHub = gitHub;
        this.syncSchedulerProperties = syncSchedulerProperties;
        this.connected = connected;
        this.clock = clock;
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
                        connected.findByWorkspaceIdAndConnectionId(workspaceId, connectionId).stream()
                                .map(GitHubConnectionSyncStateProvider::toBackfillProgress)
                                .toList()),
                vendorHealthDegraded);
    }

    @Override
    public List<SyncResourceState> resources(WorkspaceConnectionRef ref, long connectionId) {
        return connected.findByWorkspaceIdAndConnectionId(ref.workspaceId(), connectionId).stream()
                .map(GitHubConnectionSyncStateProvider::toResourceState)
                .toList();
    }

    private static SyncResourceState toResourceState(ConnectedRepository monitor) {
        Instant lastSyncedAt = latestNonNull(
                monitor.getIssuesSyncedAt(),
                monitor.getPullRequestsSyncedAt(),
                monitor.getRecentSyncError() == null ? monitor.getRepositorySyncedAt() : null);
        return new SyncResourceState(SyncResourceState.State.ACTIVE, lastSyncedAt, monitor.getSyncErrorSummary());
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
    private static RepoBackfillProgress toBackfillProgress(ConnectedRepository monitor) {
        return new RepoBackfillProgress(
                monitor.isBackfillInitialized(),
                monitor.isBackfillComplete(),
                monitor.getIssueBackfillHighWaterMark(),
                monitor.getPullRequestBackfillHighWaterMark(),
                monitor.getBackfillRemaining());
    }
}
