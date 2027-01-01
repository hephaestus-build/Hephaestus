package de.tum.cit.aet.hephaestus.organizations.workspaces.adapter;

import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceKind;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.SyncedWorkspaces;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceRoots;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
public class SyncedWorkspacesAdapter implements SyncedWorkspaces {

    private final WorkspaceRepository workspaces;
    private final WorkspaceRoots.Organizations links;

    @Override
    @Transactional(readOnly = true)
    public Optional<SyncedWorkspace> find(long workspaceId) {
        return workspaces.findById(workspaceId).map(this::synced);
    }

    @Override
    @Transactional(readOnly = true)
    public List<SyncedWorkspace> teams() {
        return synced(workspaces.findAllByKind(WorkspaceKind.TEAM), links);
    }

    private SyncedWorkspace synced(Workspace workspace) {
        return synced(workspace, links.organizationOf(workspace).orElse(null));
    }

    static List<SyncedWorkspace> synced(List<Workspace> workspaces, WorkspaceRoots.Organizations links) {
        Map<Long, Long> organizations = links.linked(workspaces.stream()
                .filter(w -> w.getMembershipConnectionId() != null)
                .collect(Collectors.toMap(Workspace::getId, Workspace::getMembershipConnectionId)));
        return workspaces.stream()
                .map(w -> synced(w, organizations.get(w.getId())))
                .toList();
    }

    static SyncedWorkspace synced(Workspace workspace, @Nullable Long organizationId) {
        return new SyncedWorkspace(
                workspace.getId(),
                workspace.getWorkspaceSlug(),
                workspace.getDisplayName(),
                workspace.getAccountLogin(),
                organizationId,
                workspace.getStatus() == Workspace.WorkspaceStatus.ACTIVE,
                workspace.isPersonal());
    }
}
