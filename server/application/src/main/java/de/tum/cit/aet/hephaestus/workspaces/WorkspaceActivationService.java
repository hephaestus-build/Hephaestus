package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.workspaces.resource.SyncSchedulerProperties;
import de.tum.cit.aet.hephaestus.workspaces.spi.OrganizationFilter;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceDataSyncTrigger;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSourceConnection;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSourceConnection.SyncCredential;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSourceConnection.SyncPause;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Activates workspaces on application startup, and one workspace when an admin resumes it: metadata population, sync
 * orchestration, and inbox consumer initialization.
 */
@Service
public class WorkspaceActivationService {

    private static final Logger log = LoggerFactory.getLogger(WorkspaceActivationService.class);

    private final SyncSchedulerProperties syncSchedulerProperties;

    private final WorkspaceRepository workspaceRepository;

    private final OrganizationFilter organizations;
    private final WorkspaceSourceConnection sourceConnection;

    /**
     * Per-kind sync triggers, collected through the SPI so workspace activation never
     * imports a specific provider's sync service. An unmapped {@link IntegrationKind} is
     * treated as "no sync needed" rather than throwing.
     */
    private final Map<IntegrationKind, WorkspaceDataSyncTrigger> dataSyncTriggers;

    private final AsyncTaskExecutor monitoringExecutor;

    public WorkspaceActivationService(
            SyncSchedulerProperties syncSchedulerProperties,
            WorkspaceRepository workspaceRepository,
            OrganizationFilter organizations,
            WorkspaceSourceConnection sourceConnection,
            List<WorkspaceDataSyncTrigger> dataSyncTriggerList,
            @Qualifier("monitoringExecutor") AsyncTaskExecutor monitoringExecutor) {
        this.syncSchedulerProperties = syncSchedulerProperties;
        this.workspaceRepository = workspaceRepository;
        this.organizations = organizations;
        this.sourceConnection = sourceConnection;
        Map<IntegrationKind, WorkspaceDataSyncTrigger> map = new EnumMap<>(IntegrationKind.class);
        for (WorkspaceDataSyncTrigger t : dataSyncTriggerList) {
            map.put(t.kind(), t);
        }
        this.dataSyncTriggers = map;
        this.monitoringExecutor = monitoringExecutor;
    }

    /**
     * The active team workspaces whose source connection can sync now. A connection that its provider suspended is not
     * here, because the end of the suspension starts a sync of its own.
     */
    Set<Long> connectedWorkspaces() {
        return workspaceRepository.findAllByKind(WorkspaceKind.TEAM).stream()
                .filter(workspace -> workspace.getStatus() == Workspace.WorkspaceStatus.ACTIVE)
                .map(Workspace::getId)
                .filter(id -> sourceConnection.activeKind(id).isPresent())
                .filter(id -> sourceConnection
                        .syncPause(id)
                        .filter(pause -> pause == SyncPause.PROVIDER_SUSPENDED)
                        .isEmpty())
                .collect(Collectors.toSet());
    }

    /**
     * Prepare the given workspaces and start monitoring/sync routines for those that are ready.
     * Runs after provisioning so the workspace catalog is populated; the installation
     * consumer is already running by then (it only needs workspaces to exist, not the full sync).
     */
    public void activateWorkspaces(Set<Long> workspaceIds) {
        List<Workspace> workspaces = workspaceRepository.findAllByKind(WorkspaceKind.TEAM).stream()
                .filter(workspace -> workspaceIds.contains(workspace.getId()))
                .toList();
        if (workspaces.isEmpty()) {
            log.info("No connected workspaces found on startup; a new connection starts its own sync.");
            return;
        }

        List<Workspace> workspacesToActivate = workspaces.stream()
                .filter(workspace -> !shouldSkipActivation(workspace))
                .toList();

        if (workspacesToActivate.isEmpty()) {
            log.info("No workspaces to activate after filtering");
            return;
        }

        log.info("Activating workspaces: count={}", workspacesToActivate.size());

        List<CompletableFuture<Void>> activationFutures = workspacesToActivate.stream()
                .map(workspace -> CompletableFuture.runAsync(() -> activateWorkspace(workspace), monitoringExecutor)
                        .exceptionally(ex -> {
                            // Catches errors outside activateWorkspace itself, e.g. thread pool rejection.
                            log.error(
                                    "Unexpected error during workspace activation: workspaceId={}",
                                    workspace.getId(),
                                    ex);
                            return null;
                        }))
                .toList();

        CompletableFuture.allOf(activationFutures.toArray(CompletableFuture[]::new))
                .thenRun(() -> log.info("Completed workspace activations: count={}", workspacesToActivate.size()))
                .exceptionally(ex -> {
                    log.error("Workspace activation completed with errors", ex);
                    return null;
                });
    }

    /**
     * Starts a resumed workspace as a server start does, but asks for the full sync also when the start runs none. A
     * paused workspace refuses the events of its repositories, and an installation that GitHub released during the
     * pause requested no sync.
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @TransactionalEventListener
    public void onResumed(WorkspaceResumedEvent event) {
        monitoringExecutor.execute(() -> {
            try {
                workspaceRepository
                        .findById(event.workspaceId())
                        .filter(workspace -> !shouldSkipActivation(workspace))
                        .ifPresent(workspace -> activate(workspace, true));
            } catch (Exception e) {
                log.error("Failed start of a resumed workspace: workspaceId={}", event.workspaceId(), e);
            }
        });
    }

    /**
     * Checks if a workspace should skip activation based on its configuration and status.
     *
     * <p>The PAT-bearing variants (GitHub PAT, GitLab PAT) require a bearer credential blob;
     * the GitHub App variant mints installation tokens on demand, so its credential blob is
     * intentionally empty and must not gate activation.
     */
    private boolean shouldSkipActivation(Workspace workspace) {
        if (workspace.getStatus() != Workspace.WorkspaceStatus.ACTIVE) {
            log.info(
                    "Skipped workspace activation: reason=notActive, workspaceId={}, status={}",
                    workspace.getId(),
                    workspace.getStatus());
            return true;
        }

        return switch (sourceConnection.syncCredential(workspace.getId())) {
            case SyncCredential.NotNeeded _, SyncCredential.Present _ -> false;
            case SyncCredential.Missing missing -> {
                log.info(
                        "Skipped workspace activation: reason=patModeWithoutToken, workspaceId={}, kind={}",
                        workspace.getId(),
                        missing.kind());
                yield true;
            }
            case SyncCredential.Unreadable unreadable -> {
                log.error(
                        "Skipped workspace activation: reason=credentialUnreadable, workspaceId={}, connectionId={}, kind={}",
                        workspace.getId(),
                        unreadable.connectionId(),
                        unreadable.kind());
                yield true;
            }
        };
    }

    /**
     * Activate a single workspace: start its inbox consumer scope from the persisted routing, then run the
     * startup sync. Webhook events are processed while the sync runs, and a sync that discovers
     * repositories reconciles the scope's filter. A workspace without a source starts no sync. For any other, the
     * startup full-sync setting decides only whether the sync includes the full data sync.
     */
    public void activateWorkspace(Workspace workspace) {
        activate(workspace, syncSchedulerProperties.runOnStartup());
    }

    private void activate(Workspace workspace, boolean fullSync) {
        if (workspace.getStatus() != Workspace.WorkspaceStatus.ACTIVE) {
            log.debug(
                    "Skipped workspace activation: reason=notActive, workspaceId={}, status={}",
                    workspace.getId(),
                    workspace.getStatus());
            return;
        }

        if (!organizations.allows(workspace.getAccountLogin())) {
            log.info("Skipped workspace activation: reason=filteredByScope, workspaceId={}", workspace.getId());
            return;
        }

        log.info("Starting monitoring: workspaceId={}, fullSync={}", workspace.getId(), fullSync);

        // Set workspace context for the sync operations (enables MDC logging).
        Long installationId =
                sourceConnection.appInstallationId(workspace.getId()).orElse(null);
        WorkspaceContext workspaceContext = WorkspaceContext.fromWorkspace(workspace, Set.of(), installationId);
        WorkspaceContextHolder.setContext(workspaceContext);
        try {
            IntegrationKind kind =
                    sourceConnection.activeKind(workspace.getId()).orElse(null);
            if (kind == null) {
                log.info("Skipped sync: reason=noActiveSource, workspaceId={}", workspace.getId());
                return;
            }
            WorkspaceDataSyncTrigger trigger = dataSyncTriggers.get(kind);
            if (trigger == null) {
                log.debug("Skipped sync: reason=noTriggerForKind, workspaceId={}, kind={}", workspace.getId(), kind);
            } else {
                trigger.syncOnStartup(workspace.getId(), fullSync);
            }

            log.info("Completed monitoring: workspaceId={}", workspace.getId());
        } catch (Exception e) {
            log.error(
                    "Failed monitoring: workspaceId={}, errorType={}",
                    workspace.getId(),
                    e.getClass().getName(),
                    e);
        } finally {
            WorkspaceContextHolder.clearContext();
        }
    }
}
