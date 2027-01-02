package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.connections.RepositoryConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLocks.RepositorySourceLocks;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.MonitoredRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.MonitoredRepository.FeatureLevels;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryMonitor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ToolRepositories;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository.MonitoredRepositoryRow;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The repositories that workspaces take from GitHub. */
@Component
@RequiredArgsConstructor
class GitHubRepositories implements ToolRepositories {
    /** GitHub gives access to a repository as a whole. */
    private static final FeatureLevels WHOLE = new FeatureLevels(Set.of(), Set.of(), null);

    private final ConnectedRepositoryRepository monitors;
    private final RepositoryConnections settings;
    private final RepositoryRepository repositories;
    private final RepositorySourceLocks locks;
    private final IdentityProviderLookup providers;

    @Override
    public List<RepositoryMonitor> ofWorkspace(long workspaceId) {
        return monitors.findByWorkspaceId(workspaceId).stream()
                .map(GitHubRepositories::monitor)
                .toList();
    }

    @Override
    public List<MonitoredRepository> repositories(long workspaceId) {
        return repositories.findMonitoredRepositories(workspaceId).stream()
                .map(GitHubRepositories::repository)
                .toList();
    }

    @Override
    public List<RepositoryMonitor> ofSource(long workspaceId, long connectionId) {
        return monitors.findActiveMonitors(workspaceId, connectionId).stream()
                .map(GitHubRepositories::monitor)
                .toList();
    }

    @Override
    public Optional<RepositoryMonitor> find(long monitorId) {
        return monitors.findById(monitorId).map(GitHubRepositories::monitor);
    }

    @Override
    public Optional<RepositoryMonitor> find(long workspaceId, long connectionId, long nativeId) {
        return monitors.findOneByWorkspaceIdAndConnectionIdAndNativeId(workspaceId, connectionId, nativeId)
                .map(GitHubRepositories::monitor);
    }

    @Override
    public Optional<RepositoryMonitor> findAt(long workspaceId, long connectionId, String path) {
        return monitors.findByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCase(workspaceId, connectionId, path)
                .map(GitHubRepositories::monitor);
    }

    @Override
    @WorkspaceAgnostic(
            "Instance-wide repository exclusion finds monitor identities; withdrawal locks and rechecks each workspace")
    public List<Long> workspacesMonitoring(long serverId, long nativeId) {
        return monitors.findWorkspaceIdsByServerIdAndNativeId(serverId, nativeId);
    }

    @Override
    public List<Long> workspacesMonitoringPath(String path) {
        return monitors.findWorkspaceIdsByNameWithOwner(path);
    }

    @Override
    public long countForRepository(long repositoryId) {
        return monitors.countForRepository(repositoryId);
    }

    @Override
    public List<Long> repositoryIds(long monitorId) {
        return monitors.findSourceRepositoryIdsOfMonitor(monitorId);
    }

    @Override
    public List<Long> removalRepositoryIds(long monitorId) {
        return monitors.findSourceRepositoryIdsForRemoval(monitorId);
    }

    @Override
    public List<Long> removalRepositoryIds(long workspaceId, @Nullable Long connectionId) {
        return monitors.findSourceRepositoryIdsForRemoval(workspaceId, connectionId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<RepositoryMonitor> add(long workspaceId, long connectionId, String path, long nativeId) {
        return locks.lockServerId(workspaceId, connectionId)
                .filter(this::isGitHub)
                .map(serverId -> {
                    var monitor = new ConnectedRepository();
                    monitor.setWorkspaceId(workspaceId);
                    monitor.setConnectionId(connectionId);
                    monitor.setServerId(serverId);
                    monitor.setNameWithOwner(path);
                    monitor.setNativeId(nativeId);
                    return monitor(monitors.saveAndFlush(monitor));
                });
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean rename(long workspaceId, long monitorId, String path) {
        var found = monitors.findByIdAndWorkspaceId(monitorId, workspaceId);
        found.ifPresent(monitor -> {
            monitor.setNameWithOwner(path);
            monitors.saveAndFlush(monitor);
        });
        return found.isPresent();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void remove(long workspaceId, long monitorId) {
        monitors.findByIdAndWorkspaceId(monitorId, workspaceId).ifPresent(monitor -> {
            // GitHub removes a repository outright. There is no pause of one repository.
            settings.remove(workspaceId, monitor.getServerId(), monitor.getNativeId(), monitor.getConnectionId());
            monitors.delete(monitor);
        });
        monitors.flush();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void clear(long workspaceId, @Nullable Long connectionId) {
        monitors.deleteAll(
                connectionId == null
                        ? monitors.findByWorkspaceId(workspaceId)
                        : monitors.findByWorkspaceIdAndConnectionId(workspaceId, connectionId));
        monitors.flush();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean claimForDeletion(long repositoryId) {
        return repositories.acquireDeletionClaim(repositoryId).isPresent();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void delete(long repositoryId) {
        repositories.deleteClaimed(repositoryId);
    }

    @Override
    public List<Reach> reachedBySeveral(long workspaceId) {
        return monitors.findShared(workspaceId).stream()
                .map(row -> new Reach(
                        row.getRepositoryId(),
                        row.getNameWithOwner(),
                        row.getConnectionId(),
                        row.getServerId(),
                        row.getNativeId(),
                        row.getChosenConnectionId(),
                        row.getActingConnectionId()))
                .toList();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void patchGeneratedPaths(long workspaceId, Map<Long, List<String>> paths) {
        if (paths.isEmpty()) return;
        for (var monitor : monitors.lockForGeneratedPaths(workspaceId, paths.keySet())) {
            var patterns = paths.get(monitor.getId());
            if (patterns != null) monitor.setGeneratedPaths(patterns);
        }
    }

    private boolean isGitHub(long serverId) {
        return providers
                .findById(serverId)
                .filter(provider -> provider.type() == IdentityProviderType.GITHUB)
                .isPresent();
    }

    private static MonitoredRepository repository(MonitoredRepositoryRow row) {
        return new MonitoredRepository(
                row.getMonitorId(),
                row.getConnectionId(),
                row.getId(),
                row.getNativeId(),
                row.getServerId(),
                row.getNameWithOwner(),
                row.getDefaultBranch(),
                row.getPublicOnProvider(),
                row.getPrivateOnProvider(),
                row.getReadersListedAt(),
                WHOLE);
    }

    private static RepositoryMonitor monitor(ConnectedRepository row) {
        boolean unread = row.getIssueRecentCursor() == null && row.getPullRequestRecentCursor() == null;
        return new RepositoryMonitor(
                row.getId(),
                row.getWorkspaceId(),
                row.getConnectionId(),
                row.getNativeId(),
                row.getNameWithOwner(),
                row.getGeneratedPaths(),
                row.getIssuesSyncedAt(),
                row.getPullRequestsSyncedAt(),
                row.getUnavailableSince(),
                row.getHistoricalBackfillSyncError() != null || (row.getRecentSyncError() != null && unread),
                row.isBackfillComplete());
    }
}
