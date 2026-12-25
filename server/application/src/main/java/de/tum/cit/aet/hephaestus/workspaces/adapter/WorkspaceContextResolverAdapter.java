package de.tum.cit.aet.hephaestus.workspaces.adapter;

import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.resource.IntegrationDispatchScope;
import de.tum.cit.aet.hephaestus.workspaces.spi.ScopeIdResolver;
import java.util.Optional;
import org.springframework.dao.support.DataAccessUtils;
import org.springframework.stereotype.Component;

@Component
public class WorkspaceContextResolverAdapter implements ScopeIdResolver {

    private final WorkspaceRepository workspaceRepository;
    private final RepositoryToMonitorRepository monitors;

    public WorkspaceContextResolverAdapter(
            WorkspaceRepository workspaceRepository, RepositoryToMonitorRepository monitors) {
        this.workspaceRepository = workspaceRepository;
        this.monitors = monitors;
    }

    @Override
    public Optional<Long> findScopeIdByOrgLogin(String organizationLogin) {
        var dispatch = IntegrationDispatchScope.current();
        if (dispatch.isPresent()) return Optional.ofNullable(dispatch.get().workspaceId());
        return workspaceRepository
                .findByAccountLoginIgnoreCase(organizationLogin)
                .map(Workspace::getId);
    }

    @Override
    public Optional<Long> findScopeIdByRepositoryName(String repositoryNameWithOwner) {
        var dispatch = IntegrationDispatchScope.current();
        if (dispatch.isPresent()) return Optional.ofNullable(dispatch.get().workspaceId());
        // Several workspaces can follow one path. A name alone then points at none of them, so this fails.
        return DataAccessUtils.optionalResult(monitors.findWorkspaceIdsByNameWithOwner(repositoryNameWithOwner));
    }
}
