package de.tum.cit.aet.hephaestus.work.scm.github.workspace;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionSources;
import de.tum.cit.aet.hephaestus.connections.connection.GitHubSource;
import de.tum.cit.aet.hephaestus.work.scm.github.sync.GitHubDataSyncService;
import de.tum.cit.aet.hephaestus.work.scm.workspace.WorkspaceRepositoryMonitorService;
import de.tum.cit.aet.hephaestus.work.spi.SyncPhase;
import de.tum.cit.aet.hephaestus.work.spi.SyncProgress;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobConflictException;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobHandle;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobRequest;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobService;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobTrigger;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobType;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceDataSyncTrigger;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.stereotype.Component;

/**
 * GitHub-side adapter that lets workspace lifecycle code (activation, post-install
 * provisioning) drive a full GraphQL sync without importing
 * {@link GitHubDataSyncService} directly.
 *
 * <p>{@link GitHubDataSyncService} (and, for the same reason, {@link SyncTargetProvider}) is
 * consumed via {@link ObjectProvider} because there is a known circular reference between the sync
 * service and the workspace activation layer (the sync service injects {@link SyncTargetProvider}
 * which in turn lives in the workspace module). Lazy lookup breaks the cycle without forcing the
 * workspace caller to know about the cycle. {@link ConnectionQueries.ActiveSources} and {@link SyncJobService}
 * have no such documented cycle, but are looked up the same defensive way for consistency with the
 * rest of this class. Active-connection writes never bypass {@link SyncJobService}; if the control
 * plane is unavailable, the sync is skipped rather than run unfenced.
 *
 * <p>{@link WorkspaceRepositoryMonitorService} injects every {@link WorkspaceDataSyncTrigger}, so this
 * class looks it up lazily too.
 */
@Component
public class GitHubWorkspaceDataSyncTrigger implements WorkspaceDataSyncTrigger {

    private static final Logger log = LoggerFactory.getLogger(GitHubWorkspaceDataSyncTrigger.class);

    private final ObjectProvider<GitHubDataSyncService> dataSyncServiceProvider;
    private final ObjectProvider<SyncTargetProvider> syncTargetProvider;
    private final ObjectProvider<ConnectionQueries.ActiveSources> activeSourcesProvider;
    private final ConnectionSources sources;
    private final ObjectProvider<SyncJobService> syncJobServiceProvider;
    private final ObjectProvider<WorkspaceRepositoryMonitorService> repositoryMonitorServiceProvider;
    private final AsyncTaskExecutor monitoringExecutor;

    public GitHubWorkspaceDataSyncTrigger(
            ObjectProvider<GitHubDataSyncService> dataSyncServiceProvider,
            ObjectProvider<SyncTargetProvider> syncTargetProvider,
            ObjectProvider<ConnectionQueries.ActiveSources> activeSourcesProvider,
            ConnectionSources sources,
            ObjectProvider<SyncJobService> syncJobServiceProvider,
            ObjectProvider<WorkspaceRepositoryMonitorService> repositoryMonitorServiceProvider,
            @Qualifier("monitoringExecutor") AsyncTaskExecutor monitoringExecutor) {
        this.dataSyncServiceProvider = dataSyncServiceProvider;
        this.syncTargetProvider = syncTargetProvider;
        this.activeSourcesProvider = activeSourcesProvider;
        this.sources = sources;
        this.syncJobServiceProvider = syncJobServiceProvider;
        this.repositoryMonitorServiceProvider = repositoryMonitorServiceProvider;
        this.monitoringExecutor = monitoringExecutor;
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITHUB;
    }

    /**
     * Resolves the active GitHub connection ID and, when both it and {@link
     * SyncJobService} are available, records the lifecycle sync as an {@code INITIAL}/{@code
     * LIFECYCLE} job. A workspace without an active Connection still uses the bootstrap fallback;
     * an active Connection never runs untracked. An already-active job skips this run.
     */
    @Override
    public void syncAllRepositories(long workspaceId) {
        // A live row still needs a tracked job even if its settings cannot identify an installation.
        var active = activeSourcesProvider.getIfAvailable();
        Optional<Long> connectionId = active == null ? Optional.empty() : active.findActiveId(workspaceId, kind());
        if (connectionId.isEmpty()) {
            dataSyncServiceProvider.getObject().syncAllRepositories(workspaceId);
            return;
        }
        runLifecycleJob(
                workspaceId,
                connectionId.get(),
                SyncJobType.INITIAL,
                handle -> dataSyncServiceProvider.getObject().syncAllRepositories(workspaceId, handle));
    }

    /**
     * Runs the first sync of a connection as one {@code INITIAL} job. The repositories of an App installation come from
     * GitHub, because no event names all of them.
     */
    public void syncNewConnection(long workspaceId) {
        sources.findActiveGitHub(workspaceId)
                .filter(source -> source.installationId() != null)
                .ifPresentOrElse(
                        source -> syncInstallation(workspaceId, source, SyncJobType.INITIAL, true),
                        () -> syncAllRepositories(workspaceId));
    }

    /**
     * A GitHub App workspace first reconciles its monitored repositories with the installation, then runs the
     * full sync if {@code fullSync} is set. A GitHub PAT workspace, or a workspace without an active connection, keeps
     * the default behavior.
     */
    @Override
    public void syncOnStartup(long workspaceId, boolean fullSync) {
        sources.findActiveGitHub(workspaceId)
                .filter(source -> source.installationId() != null)
                .ifPresentOrElse(
                        source -> syncInstallation(workspaceId, source, SyncJobType.RECONCILIATION, fullSync),
                        () -> WorkspaceDataSyncTrigger.super.syncOnStartup(workspaceId, fullSync));
    }

    /**
     * Both steps run in one {@code LIFECYCLE} job, because the reconciliation can remove monitors of repositories that
     * the installation no longer covers. The monitor transaction commits before the sync starts, so the sync and the
     * scope consumer see the reconciled monitors.
     */
    private void syncInstallation(long workspaceId, GitHubSource source, SyncJobType type, boolean fullSync) {
        long installationId = Objects.requireNonNull(source.installationId());
        runLifecycleJob(workspaceId, source.connectionId(), type, handle -> {
            if (!repositoryMonitorServiceProvider
                    .getObject()
                    .ensureAllInstallationRepositoriesCovered(installationId, null, true)) {
                handle.reportWarnings(SyncProgress.of(SyncPhase.REPOSITORIES, "Repository discovery did not finish."));
                return;
            }
            if (fullSync) {
                dataSyncServiceProvider.getObject().syncAllRepositories(workspaceId, handle);
            }
        });
    }

    private void runLifecycleJob(long workspaceId, long connectionId, SyncJobType type, Consumer<SyncJobHandle> body) {
        SyncJobService syncJobService = syncJobServiceProvider.getIfAvailable();
        if (syncJobService == null) {
            log.warn("Skipped lifecycle sync: reason=syncJobServiceUnavailable, workspaceId={}", workspaceId);
            return;
        }
        try {
            syncJobService.run(
                    new SyncJobRequest(
                            workspaceId, connectionId, IntegrationKind.GITHUB, type, SyncJobTrigger.LIFECYCLE, null),
                    body);
        } catch (SyncJobConflictException e) {
            log.info(
                    "Skipped lifecycle sync: reason=activeJobAlready, workspaceId={}, activeJobId={}",
                    workspaceId,
                    e.activeJob().getId());
        }
    }

    @Override
    public void syncSingleSyncTarget(long syncTargetId) {
        SyncTargetProvider provider = syncTargetProvider.getIfAvailable();
        if (provider == null) {
            return;
        }
        provider.findSyncTargetById(syncTargetId)
                .ifPresent(target -> monitoringExecutor.execute(() -> syncTarget(target)));
    }

    private void syncTarget(SyncTargetProvider.SyncTarget target) {
        var active = activeSourcesProvider.getIfAvailable();
        SyncJobService syncJobService = syncJobServiceProvider.getIfAvailable();
        if (active == null || syncJobService == null) {
            log.warn(
                    "Skipped single-target sync: reason=controlPlaneUnavailable, workspaceId={}, syncTargetId={}",
                    target.scopeId(),
                    target.id());
            return;
        }
        var connection = active.findActiveId(target.scopeId(), kind());
        if (connection.isEmpty()) {
            log.debug(
                    "Skipped single-target sync: reason=noActiveConnection, workspaceId={}, syncTargetId={}",
                    target.scopeId(),
                    target.id());
            return;
        }
        try {
            syncJobService.run(
                    new SyncJobRequest(
                            target.scopeId(),
                            connection.get(),
                            IntegrationKind.GITHUB,
                            SyncJobType.INITIAL,
                            SyncJobTrigger.LIFECYCLE,
                            null),
                    // The job handle is NOT threaded into syncSyncTarget: a single sync-target refresh is a
                    // short, indivisible GraphQL unit, so cooperative cancel/progress (which only make sense
                    // across the multi-repo loop of a full sync) add nothing here. When a broader sync is
                    // already running on this connection, the SyncJobConflictException below intentionally
                    // absorbs this single-target resync, since the in-flight full sync already covers it.
                    handle -> {
                        if (!dataSyncServiceProvider.getObject().syncSyncTarget(target)) {
                            handle.reportWarnings(SyncProgress.ofResource(
                                    SyncPhase.REPOSITORIES,
                                    "Repository refresh did not complete.",
                                    target.repositoryNameWithOwner(),
                                    null,
                                    null));
                        }
                    });
        } catch (SyncJobConflictException e) {
            log.info(
                    "Skipped single-target sync: reason=activeJobAlready, workspaceId={}, syncTargetId={}, activeJobId={}",
                    target.scopeId(),
                    target.id(),
                    e.activeJob().getId());
        }
    }
}
