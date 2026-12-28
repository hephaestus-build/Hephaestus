package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.resource.SyncSchedulerProperties;
import de.tum.cit.aet.hephaestus.workspaces.spi.OrganizationFilter;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSyncStart;
import java.util.List;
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
 * Activates workspaces on application startup, and one workspace when an admin resumes it. Each workspace starts in a
 * task of its own.
 */
@Service
public class WorkspaceActivationService {

    private static final Logger log = LoggerFactory.getLogger(WorkspaceActivationService.class);

    private final SyncSchedulerProperties syncSchedulerProperties;

    private final WorkspaceRepository workspaceRepository;

    private final OrganizationFilter organizations;
    private final WorkspaceSyncStart sync;

    private final AsyncTaskExecutor monitoringExecutor;

    public WorkspaceActivationService(
            SyncSchedulerProperties syncSchedulerProperties,
            WorkspaceRepository workspaceRepository,
            OrganizationFilter organizations,
            WorkspaceSyncStart sync,
            @Qualifier("monitoringExecutor") AsyncTaskExecutor monitoringExecutor) {
        this.syncSchedulerProperties = syncSchedulerProperties;
        this.workspaceRepository = workspaceRepository;
        this.organizations = organizations;
        this.sync = sync;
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
                .filter(sync::hasSource)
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

        log.info("Activating workspaces: count={}", workspaces.size());

        List<CompletableFuture<Void>> activationFutures = workspaces.stream()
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
                .thenRun(() -> log.info("Completed workspace activations: count={}", workspaces.size()))
                .exceptionally(ex -> {
                    log.error("Workspace activation completed with errors", ex);
                    return null;
                });
    }

    /**
     * Starts a resumed workspace as a server start does, but asks for the full sync also when the start runs none. A
     * paused workspace refuses the events of its repositories, and the end of a GitHub suspension during the
     * pause started no sync.
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @TransactionalEventListener
    public void onResumed(WorkspaceResumedEvent event) {
        monitoringExecutor.execute(() -> {
            try {
                workspaceRepository.findById(event.workspaceId()).ifPresent(workspace -> activate(workspace, true));
            } catch (Exception e) {
                log.error("Failed start of a resumed workspace: workspaceId={}", event.workspaceId(), e);
            }
        });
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
            log.info(
                    "Skipped workspace activation: reason=notActive, workspaceId={}, status={}",
                    workspace.getId(),
                    workspace.getStatus());
            return;
        }

        if (workspace.getAccountLogin() == null || !organizations.allows(workspace.getAccountLogin())) {
            log.info("Skipped workspace activation: reason=filteredByScope, workspaceId={}", workspace.getId());
            return;
        }

        log.info("Starting monitoring: workspaceId={}, fullSync={}", workspace.getId(), fullSync);

        sync.start(WorkspaceContext.fromWorkspace(workspace, Set.of(), null), fullSync);
    }
}
