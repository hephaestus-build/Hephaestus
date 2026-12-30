package de.tum.cit.aet.hephaestus.work.scm.workspace.adapter;

import de.tum.cit.aet.hephaestus.connections.contract.ConnectedRepositories;
import de.tum.cit.aet.hephaestus.connections.contract.FirstRepository;
import de.tum.cit.aet.hephaestus.connections.contract.InstalledAccount;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySelection;
import de.tum.cit.aet.hephaestus.connections.contract.SelectedRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationService;
import de.tum.cit.aet.hephaestus.work.scm.workspace.InstalledRepositories;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitorCommands;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitorQuery;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitorQuery.MonitoredRepository;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitorSources;
import de.tum.cit.aet.hephaestus.work.spi.WorkspaceSyncStates;
import de.tum.cit.aet.hephaestus.work.workspace.WorkspaceScopeFilter;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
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
    private final RepositoryMonitorSources sources;
    private final RepositoryMonitorQuery monitors;
    private final WorkspaceScopeFilter scopeFilter;
    private final OrganizationService organizations;
    private final InstalledRepositories installed;
    private final WorkspaceSummaryQuery workspaces;
    private final WorkspaceSyncStates states;
    private final RepositoryMonitorCommands commands;

    @Override
    public boolean isExcluded(String nameWithOwner, @Nullable Long nativeId) {
        return scopeFilter.refusesNew(nameWithOwner, nativeId);
    }

    @Override
    public Set<Long> followedIds(long workspaceId, long connectionId) {
        return sources.monitoredNativeIds(workspaceId, connectionId);
    }

    @Override
    public List<String> names(long workspaceId, long connectionId, Set<Long> ids) {
        return sources.monitoredNames(workspaceId, connectionId, ids);
    }

    @Override
    public Set<Long> reachableIds(long workspaceId, long connectionId) {
        return monitors.available(workspaceId, connectionId).stream()
                .map(MonitoredRepository::nativeId)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    @Override
    public List<Long> workspacesFollowing(String nameWithOwner) {
        return scopeFilter.isRepositoryAllowed(nameWithOwner)
                ? monitors.workspacesMonitoringPath(nameWithOwner)
                : List.of();
    }

    @Override
    public Optional<Long> organizationId(long providerId, long accountId) {
        return organizations.findId(accountId, providerId);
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
                commands.add(workspaceId, connectionId, repository.nameWithOwner(), repository.nativeId()));
    }
}
