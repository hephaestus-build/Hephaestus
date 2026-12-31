package de.tum.cit.aet.hephaestus.workspaces.adapter;

import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.ClosedWorkspaceErasure;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRoots;
import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class ClosedWorkspaceErasureAdapter implements ClosedWorkspaceErasure {
    private final WorkspaceRepository workspaces;
    private final WorkspaceLifecycleService lifecycle;
    private final WorkspaceRoots.Organizations links;

    public ClosedWorkspaceErasureAdapter(
            WorkspaceRepository workspaces, WorkspaceLifecycleService lifecycle, WorkspaceRoots.Organizations links) {
        this.workspaces = workspaces;
        this.lifecycle = lifecycle;
        this.links = links;
    }

    @Override
    @Transactional(readOnly = true)
    public List<DueErasure> due(Instant now) {
        return SyncedWorkspacesAdapter.synced(workspaces.findDueForErasure(now), links).stream()
                .map(workspace -> new DueErasure(workspace.id(), workspace.organizationId()))
                .toList();
    }

    @Override
    public boolean eraseIfDue(long workspaceId, Instant now) {
        return lifecycle.eraseClosedWorkspace(workspaceId, now);
    }
}
