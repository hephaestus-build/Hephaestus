package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.workspaces.spi.OrganizationFilter;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceEventScope;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@Transactional(readOnly = true)
class WorkspaceEventScopeAdapter implements WorkspaceEventScope {
    private final WorkspaceRepository workspaces;
    private final OrganizationFilter organizations;

    WorkspaceEventScopeAdapter(WorkspaceRepository workspaces, OrganizationFilter organizations) {
        this.workspaces = workspaces;
        this.organizations = organizations;
    }

    @Override
    public List<Long> ofAccount(String login) {
        return workspaces.findAllByAccountLoginIgnoreCase(login).stream()
                .map(Workspace::getId)
                .toList();
    }

    @Override
    public Optional<Admitted> admitted(long workspaceId) {
        return inStatus(workspaceId, Set.of(Workspace.WorkspaceStatus.ACTIVE));
    }

    @Override
    public Optional<Admitted> admittedWhilePaused(long workspaceId) {
        return inStatus(workspaceId, Set.of(Workspace.WorkspaceStatus.ACTIVE, Workspace.WorkspaceStatus.SUSPENDED));
    }

    private Optional<Admitted> inStatus(long workspaceId, Set<Workspace.WorkspaceStatus> statuses) {
        return workspaces
                .findById(workspaceId)
                .filter(workspace -> statuses.contains(workspace.getStatus()))
                .filter(workspace -> organizations.allows(workspace.getAccountLogin()))
                .map(workspace -> new Admitted(workspaceId, workspace.getAccountLogin()));
    }
}
