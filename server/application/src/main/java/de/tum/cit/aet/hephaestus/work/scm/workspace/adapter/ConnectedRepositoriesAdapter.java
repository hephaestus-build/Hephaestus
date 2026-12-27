package de.tum.cit.aet.hephaestus.work.scm.workspace.adapter;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectedRepositories;
import de.tum.cit.aet.hephaestus.connections.connection.FirstRepository;
import de.tum.cit.aet.hephaestus.connections.connection.InstalledAccount;
import de.tum.cit.aet.hephaestus.connections.connection.RepositorySelection;
import de.tum.cit.aet.hephaestus.connections.provider.SelectedRepository;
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
    public void followFirst(long workspaceId, boolean all, List<SelectedRepository> first) {
        var _ = workspaces.findStateForUpdate(workspaceId).orElseThrow();
        states.select(workspaceId, all ? RepositorySelection.ALL : RepositorySelection.SELECTED);
        first.forEach(repository -> commands.add(workspaceId, repository.nameWithOwner(), repository.nativeId()));
    }
}
