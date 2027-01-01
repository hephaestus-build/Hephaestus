package de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.adapter;

import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectedRepositories;
import de.tum.cit.aet.hephaestus.context.connections.contract.FirstRepository;
import de.tum.cit.aet.hephaestus.context.connections.contract.InstalledAccount;
import de.tum.cit.aet.hephaestus.context.connections.contract.RepositorySelection;
import de.tum.cit.aet.hephaestus.context.connections.contract.SelectedRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.InstalledRepositories;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryMonitor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryMonitors;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkspaceSyncStates;
import de.tum.cit.aet.hephaestus.context.queries.workspace.WorkspaceScopeFilter;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceSummaryQuery;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
public class ConnectedRepositoriesAdapter implements ConnectedRepositories {
    private final RepositoryMonitors monitors;
    private final WorkspaceScopeFilter scopeFilter;
    private final InstalledRepositories installed;
    private final WorkspaceSummaryQuery workspaces;
    private final WorkspaceSyncStates states;

    @Override
    public boolean isExcluded(String nameWithOwner, @Nullable Long nativeId) {
        return scopeFilter.refusesNew(nameWithOwner, nativeId);
    }

    @Override
    public Set<Long> followedIds(long workspaceId, long connectionId) {
        return monitors.ofSource(workspaceId, connectionId).stream()
                .map(RepositoryMonitor::nativeId)
                .collect(Collectors.toSet());
    }

    @Override
    public List<String> names(long workspaceId, long connectionId, Set<Long> ids) {
        return monitors.ofSource(workspaceId, connectionId).stream()
                .filter(monitor -> ids.contains(monitor.nativeId()))
                .map(RepositoryMonitor::path)
                .sorted()
                .toList();
    }

    @Override
    public Set<Long> reachableIds(long workspaceId, long connectionId) {
        return monitors.ofSource(workspaceId, connectionId).stream()
                .filter(monitor -> monitor.unavailableSince() == null)
                .map(RepositoryMonitor::nativeId)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    @Override
    public List<Long> workspacesFollowing(String nameWithOwner) {
        return scopeFilter.isRepositoryAllowed(nameWithOwner)
                ? monitors.workspacesMonitoringPath(nameWithOwner)
                : List.of();
    }

    @Override
    public Optional<Long> organizationId(long serverId, long accountId) {
        return installed.organizationId(serverId, accountId);
    }

    @Override
    public void follow(
            long installationId,
            InstalledAccount account,
            @Nullable Long workspaceId,
            boolean storesProfile,
            List<FirstRepository> repositories) {
        installed.follow(installationId, account, workspaceId, storesProfile, repositories);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void followFirst(
            long workspaceId, long connectionId, RepositorySelection selection, List<SelectedRepository> first) {
        var _ = workspaces.findStateForUpdate(workspaceId).orElseThrow();
        states.select(workspaceId, connectionId, selection);
        first.forEach(repository ->
                monitors.add(workspaceId, connectionId, repository.nameWithOwner(), repository.nativeId()));
    }
}
