package de.tum.cit.aet.hephaestus.work.workspace.adapter;

import de.tum.cit.aet.hephaestus.work.spi.ScopeIdResolver;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.resource.IntegrationDispatchScope;
import de.tum.cit.aet.hephaestus.workspaces.spi.SyncedWorkspaces;
import java.util.Optional;
import org.springframework.dao.support.DataAccessUtils;
import org.springframework.stereotype.Component;

@Component
public class WorkspaceContextResolverAdapter implements ScopeIdResolver {

    private final SyncedWorkspaces workspaces;
    private final RepositoryToMonitorRepository monitors;

    public WorkspaceContextResolverAdapter(SyncedWorkspaces workspaces, RepositoryToMonitorRepository monitors) {
        this.workspaces = workspaces;
        this.monitors = monitors;
    }

    @Override
    public Optional<Long> findScopeIdByOrgLogin(String organizationLogin) {
        var dispatch = IntegrationDispatchScope.current();
        if (dispatch.isPresent()) return Optional.ofNullable(dispatch.get().workspaceId());
        return workspaces.idByAccountLogin(organizationLogin);
    }

    @Override
    public Optional<Long> findScopeIdByRepositoryName(String repositoryNameWithOwner) {
        var dispatch = IntegrationDispatchScope.current();
        if (dispatch.isPresent()) return Optional.ofNullable(dispatch.get().workspaceId());
        // Several workspaces can follow one path. A name alone then points at none of them, so this fails.
        return DataAccessUtils.optionalResult(monitors.findWorkspaceIdsByNameWithOwner(repositoryNameWithOwner));
    }
}
