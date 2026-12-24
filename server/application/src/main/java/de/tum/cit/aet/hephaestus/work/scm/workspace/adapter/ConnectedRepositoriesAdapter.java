package de.tum.cit.aet.hephaestus.work.scm.workspace.adapter;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectedRepositories;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceScopeFilter;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositoryMonitorQuery;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositoryMonitorQuery.MonitoredRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositoryMonitorSources;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class ConnectedRepositoriesAdapter implements ConnectedRepositories {
    private final RepositoryMonitorSources sources;
    private final RepositoryMonitorQuery monitors;
    private final WorkspaceScopeFilter scopeFilter;

    @Override
    public Set<Long> followedIds(long workspaceId) {
        return sources.monitoredNativeIds(workspaceId);
    }

    @Override
    public List<String> names(long workspaceId, Set<Long> ids) {
        return sources.monitoredNames(workspaceId, ids);
    }

    @Override
    public Set<Long> reachableIds(long workspaceId) {
        return monitors.available(workspaceId).stream()
                .map(MonitoredRepository::nativeId)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    @Override
    public List<Long> workspacesFollowing(String nameWithOwner) {
        return scopeFilter.isRepositoryAllowed(nameWithOwner)
                ? monitors.workspacesMonitoringPath(nameWithOwner)
                : List.of();
    }
}
