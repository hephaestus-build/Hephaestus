package de.tum.cit.aet.hephaestus.workspaces.adapter;

import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceKind;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.SyncedWorkspaces;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
public class SyncedWorkspacesAdapter implements SyncedWorkspaces {

    private final WorkspaceRepository workspaces;

    @Override
    @Transactional(readOnly = true)
    public Optional<SyncedWorkspace> find(long workspaceId) {
        return workspaces.findById(workspaceId).map(SyncedWorkspacesAdapter::synced);
    }

    @Override
    @Transactional(readOnly = true)
    public List<SyncedWorkspace> teams() {
        return workspaces.findAllByKind(WorkspaceKind.TEAM).stream()
                .map(SyncedWorkspacesAdapter::synced)
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Long> idByAccountLogin(String accountLogin) {
        return workspaces.findByAccountLoginIgnoreCase(accountLogin).map(Workspace::getId);
    }

    static SyncedWorkspace synced(Workspace workspace) {
        return new SyncedWorkspace(
                workspace.getId(),
                workspace.getWorkspaceSlug(),
                workspace.getDisplayName(),
                workspace.getAccountLogin(),
                workspace.getOrganizationId(),
                workspace.getStatus() == Workspace.WorkspaceStatus.ACTIVE,
                workspace.isPersonal());
    }
}
