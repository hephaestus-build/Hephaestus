package de.tum.cit.aet.hephaestus.work.scm.github.workspace;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection.InstallationFacts;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.work.scm.github.sync.GitHubDataSyncService;
import de.tum.cit.aet.hephaestus.work.scm.workspace.WorkspaceDataSyncTrigger;
import de.tum.cit.aet.hephaestus.work.scm.workspace.WorkspaceRepositoryMonitorService;
import de.tum.cit.aet.hephaestus.work.spi.SyncExecutionHandle;
import de.tum.cit.aet.hephaestus.work.spi.SyncPhase;
import de.tum.cit.aet.hephaestus.work.spi.SyncProgress;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobConflictException;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobHandle;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobRequest;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobService;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobTrigger;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobType;
import java.time.Duration;
import java.util.Optional;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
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
 * workspace caller to know about the cycle. {@link SyncJobService}
 * has no such documented cycle, but is looked up the same defensive way for consistency with the
 * rest of this class. Active-connection writes never bypass {@link SyncJobService}; if the control
 * plane is unavailable, the sync is skipped rather than run unfenced.
 *
 * <p>{@link WorkspaceRepositoryMonitorService} injects every {@link WorkspaceDataSyncTrigger}, so this
 * class looks it up lazily too.
 */
@Component
public class GitHubDataSyncTrigger implements WorkspaceDataSyncTrigger {

    private static final Logger log = LoggerFactory.getLogger(GitHubDataSyncTrigger.class);

    private final ObjectProvider<GitHubDataSyncService> dataSyncServiceProvider;
    private final ObjectProvider<SyncTargetProvider> syncTargetProvider;
    private final ActiveConnections sources;
    private final ObjectProvider<SyncJobService> syncJobServiceProvider;
    private final ObjectProvider<WorkspaceRepositoryMonitorService> repositoryMonitorServiceProvider;
    private final AsyncTaskExecutor monitoringExecutor;
    private final Duration untilNextTry;

    @Autowired
    public GitHubDataSyncTrigger(
            ObjectProvider<GitHubDataSyncService> dataSyncServiceProvider,
            ObjectProvider<SyncTargetProvider> syncTargetProvider,
            ActiveConnections sources,
            ObjectProvider<SyncJobService> syncJobServiceProvider,
            ObjectProvider<WorkspaceRepositoryMonitorService> repositoryMonitorServiceProvider,
            @Qualifier("monitoringExecutor") AsyncTaskExecutor monitoringExecutor) {
        this(
                dataSyncServiceProvider,
                syncTargetProvider,
                sources,
                syncJobServiceProvider,
                repositoryMonitorServiceProvider,
                monitoringExecutor,
                Duration.ofSeconds(10));
    }

    GitHubDataSyncTrigger(
            ObjectProvider<GitHubDataSyncService> dataSyncServiceProvider,
            ObjectProvider<SyncTargetProvider> syncTargetProvider,
            ActiveConnections sources,
            ObjectProvider<SyncJobService> syncJobServiceProvider,
            ObjectProvider<WorkspaceRepositoryMonitorService> repositoryMonitorServiceProvider,
            AsyncTaskExecutor monitoringExecutor,
            Duration untilNextTry) {
        this.dataSyncServiceProvider = dataSyncServiceProvider;
        this.syncTargetProvider = syncTargetProvider;
        this.sources = sources;
        this.syncJobServiceProvider = syncJobServiceProvider;
        this.repositoryMonitorServiceProvider = repositoryMonitorServiceProvider;
        this.monitoringExecutor = monitoringExecutor;
        this.untilNextTry = untilNextTry;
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
        var source = sources.findActive(workspaceId, kind());
        if (source.isEmpty()) {
            dataSyncServiceProvider.getObject().syncAllRepositories(workspaceId);
            return;
        }
        runLifecycleJob(
                workspaceId,
                source.get(),
                SyncJobType.INITIAL,
                handle -> dataSyncServiceProvider.getObject().syncAllRepositories(workspaceId, handle));
    }

    /** A first read must discover the installation's monitors before it syncs them. */
    public void syncNewConnection(long workspaceId, SyncExecutionHandle handle) {
        var installation = sources.findActive(workspaceId, kind()).flatMap(InstallationFacts::installationOf);
        if (installation.isPresent()) syncInstallation(workspaceId, installation.get(), true, handle);
        else dataSyncServiceProvider.getObject().syncAllRepositories(workspaceId, handle);
    }

    /**
     * A GitHub App workspace first reconciles its monitored repositories with the installation, then runs the
     * full sync if {@code fullSync} is set. A GitHub PAT workspace, or a workspace without an active connection, keeps
     * the default behavior.
     */
    @Override
    public void syncOnStartup(long workspaceId, boolean fullSync) {
        sources.findActive(workspaceId, kind())
                .filter(source -> InstallationFacts.installationOf(source).isPresent())
                .ifPresentOrElse(
                        source -> runLifecycleJob(
                                workspaceId,
                                source,
                                SyncJobType.RECONCILIATION,
                                handle -> syncInstallation(
                                        workspaceId,
                                        InstallationFacts.installationOf(source).orElseThrow(),
                                        fullSync,
                                        handle)),
                        () -> WorkspaceDataSyncTrigger.super.syncOnStartup(workspaceId, fullSync));
    }

    /**
     * Both steps run in one {@code LIFECYCLE} job, because the reconciliation can remove monitors of repositories that
     * the installation no longer covers. The monitor transaction commits before the sync starts, so the sync and the
     * scope consumer see the reconciled monitors.
     */
    private void syncInstallation(long workspaceId, long installationId, boolean fullSync, SyncExecutionHandle handle) {
        if (!repositoryMonitorServiceProvider
                .getObject()
                .ensureAllInstallationRepositoriesCovered(installationId, null, true)) {
            handle.reportWarnings(SyncProgress.of(SyncPhase.REPOSITORIES, "Repository discovery did not finish."));
            return;
        }
        if (fullSync) dataSyncServiceProvider.getObject().syncAllRepositories(workspaceId, handle);
    }

    /** GitHub answers no request of a suspended installation. The end of the suspension starts a sync of its own. */
    private void runLifecycleJob(
            long workspaceId, ActiveConnection source, SyncJobType type, Consumer<SyncJobHandle> body) {
        if (source.has(ConnectionProblemType.PROVIDER_SUSPENDED)) {
            log.info("Skipped lifecycle sync: reason=providerSuspended, workspaceId={}", workspaceId);
            return;
        }
        SyncJobService syncJobService = syncJobServiceProvider.getIfAvailable();
        if (syncJobService == null) {
            log.warn("Skipped lifecycle sync: reason=syncJobServiceUnavailable, workspaceId={}", workspaceId);
            return;
        }
        try {
            syncJobService.run(
                    new SyncJobRequest(
                            workspaceId,
                            source.connectionId(),
                            IntegrationKind.GITHUB,
                            type,
                            SyncJobTrigger.LIFECYCLE,
                            null),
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
                .ifPresent(target -> monitoringExecutor.execute(() -> syncWhenFree(provider, target)));
    }

    /**
     * Waits for a job that already runs on the connection, because that job read its list of repositories before this
     * one was added. The executor has a virtual thread for each task, so the wait holds up no other sync.
     */
    private void syncWhenFree(SyncTargetProvider provider, SyncTargetProvider.SyncTarget added) {
        Optional<SyncTargetProvider.SyncTarget> target = Optional.of(added);
        while (target.isPresent() && !syncTarget(target.get())) {
            try {
                Thread.sleep(untilNextTry);
            } catch (InterruptedException _) {
                Thread.currentThread().interrupt();
                return;
            }
            // It can be removed in the meantime.
            target = provider.findSyncTargetById(added.id());
        }
    }

    /** Whether nothing is left to do. False while another job runs on the connection. */
    private boolean syncTarget(SyncTargetProvider.SyncTarget target) {
        SyncJobService syncJobService = syncJobServiceProvider.getIfAvailable();
        if (syncJobService == null) {
            log.warn(
                    "Skipped single-target sync: reason=controlPlaneUnavailable, workspaceId={}, syncTargetId={}",
                    target.scopeId(),
                    target.id());
            return true;
        }
        var connection = sources.findActive(target.scopeId(), kind());
        if (connection.isEmpty()) {
            log.debug(
                    "Skipped single-target sync: reason=noActiveConnection, workspaceId={}, syncTargetId={}",
                    target.scopeId(),
                    target.id());
            return true;
        }
        if (connection.get().has(ConnectionProblemType.PROVIDER_SUSPENDED)) {
            // The sync at the end of the suspension reads every monitored repository.
            log.debug(
                    "Skipped single-target sync: reason=providerSuspended, workspaceId={}, syncTargetId={}",
                    target.scopeId(),
                    target.id());
            return true;
        }
        try {
            syncJobService.run(
                    new SyncJobRequest(
                            target.scopeId(),
                            connection.get().connectionId(),
                            IntegrationKind.GITHUB,
                            SyncJobType.INITIAL,
                            SyncJobTrigger.LIFECYCLE,
                            null),
                    // The job handle is NOT threaded into syncAddedTarget: a single sync-target refresh is a
                    // short, indivisible GraphQL unit, so cooperative cancel/progress (which only make sense
                    // across the multi-repo loop of a full sync) add nothing here.
                    handle -> {
                        try {
                            if (!dataSyncServiceProvider.getObject().syncAddedTarget(target)) {
                                handle.reportWarnings(SyncProgress.ofResource(
                                        SyncPhase.REPOSITORIES,
                                        "Repository refresh did not complete.",
                                        target.repositoryNameWithOwner(),
                                        null,
                                        null));
                            }
                        } catch (ConnectionEndedException e) {
                            handle.reportCancelled();
                        }
                    });
            return true;
        } catch (SyncJobConflictException e) {
            log.debug(
                    "Postponed single-target sync: reason=activeJobAlready, workspaceId={}, syncTargetId={}, activeJobId={}",
                    target.scopeId(),
                    target.id(),
                    e.activeJob().getId());
            return false;
        }
    }
}
