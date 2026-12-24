package de.tum.cit.aet.hephaestus.workspaces.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredWorkspacePurges;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.time.Instant;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Erasure recovery purges a restored workspace again through the workspace lifecycle. */
@Component
class WorkspacePurgeRecoveryAdapter implements RestoredWorkspacePurges {
    private final WorkspaceLifecycleService lifecycle;
    private final WorkspaceRepository workspaces;

    WorkspacePurgeRecoveryAdapter(WorkspaceLifecycleService lifecycle, WorkspaceRepository workspaces) {
        this.lifecycle = lifecycle;
        this.workspaces = workspaces;
    }

    @Override
    public boolean purgeAgain(long workspaceId) {
        return lifecycle.purgeAgain(workspaceId);
    }

    @Override
    @Transactional
    public void requestDeletionAgain(long workspaceId, Instant requestedAt) {
        workspaces
                .findByIdForUpdate(workspaceId)
                .filter(workspace -> workspace.getStatus() != Workspace.WorkspaceStatus.PURGED)
                .filter(workspace -> workspace.requestDeletion(requestedAt))
                .ifPresent(workspaces::save);
    }

    @Override
    public boolean holds(long workspaceId) {
        return workspaces
                .findById(workspaceId)
                .filter(workspace -> workspace.getStatus() != Workspace.WorkspaceStatus.PURGED)
                .isPresent();
    }
}
