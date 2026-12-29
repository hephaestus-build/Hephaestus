package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspaceResumedEvent;
import de.tum.cit.aet.hephaestus.workspaces.spi.OrganizationFilter;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSyncStart;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;

/** Request a sync after the transaction that resumes the workspace commits. */
@Service
public class WorkspaceActivationService {

    private static final Logger log = LoggerFactory.getLogger(WorkspaceActivationService.class);

    private final WorkspaceRepository workspaceRepository;

    private final OrganizationFilter organizations;
    private final WorkspaceSyncStart sync;

    public WorkspaceActivationService(
            WorkspaceRepository workspaceRepository, OrganizationFilter organizations, WorkspaceSyncStart sync) {
        this.workspaceRepository = workspaceRepository;
        this.organizations = organizations;
        this.sync = sync;
    }

    @Async("monitoringExecutor")
    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void onResumed(WorkspaceResumedEvent event) {
        workspaceRepository.findById(event.workspaceId()).ifPresent(this::activate);
    }

    private void activate(Workspace workspace) {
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

        sync.start(WorkspaceContext.fromWorkspace(workspace, Set.of(), null));
    }
}
