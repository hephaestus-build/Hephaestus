package de.tum.cit.aet.hephaestus.organizations.workspaces.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OrganizationWorkspacePurge;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredWorkspacePurges;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import java.util.List;
import org.springframework.stereotype.Component;

/** Erasure recovery purges a restored workspace again through the workspace lifecycle. */
@Component
class WorkspacePurgeRecoveryAdapter implements RestoredWorkspacePurges, OrganizationWorkspacePurge {
    private final WorkspaceLifecycleService lifecycle;
    private final WorkspaceRepository workspaces;

    WorkspacePurgeRecoveryAdapter(WorkspaceLifecycleService lifecycle, WorkspaceRepository workspaces) {
        this.lifecycle = lifecycle;
        this.workspaces = workspaces;
    }

    @Override
    public List<Long> remaining() {
        return workspaces.findUnpurgedIds();
    }

    @Override
    public boolean eraseForOrganization(long workspaceId) {
        return lifecycle.eraseForOrganization(workspaceId);
    }

    @Override
    public boolean purgeAgain(long workspaceId) {
        return lifecycle.purgeAgain(workspaceId);
    }

    @Override
    public boolean holds(long workspaceId) {
        return workspaces
                .findById(workspaceId)
                .filter(workspace -> workspace.getStatus() != Workspace.WorkspaceStatus.PURGED)
                .isPresent();
    }
}
