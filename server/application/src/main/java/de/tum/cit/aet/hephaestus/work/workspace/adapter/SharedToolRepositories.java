package de.tum.cit.aet.hephaestus.work.workspace.adapter;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks.RepositorySourceLocks;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitor;
import de.tum.cit.aet.hephaestus.work.spi.ToolRepositories;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** GitHub and GitLab in the table that both share. Each tool replaces it with a bean on its own tables. */
@Component
@RequiredArgsConstructor
public class SharedToolRepositories implements ToolRepositories {
    private final RepositoryToMonitorRepository monitors;
    private final RepositorySourceLocks locks;

    @Override
    public List<RepositoryMonitor> ofWorkspace(long workspaceId) {
        return monitors.findByWorkspaceId(workspaceId).stream()
                .map(SharedToolRepositories::monitor)
                .toList();
    }

    @Override
    public List<RepositoryMonitor> ofSource(long workspaceId, long connectionId) {
        return monitors.findActiveMonitors(workspaceId, connectionId).stream()
                .map(SharedToolRepositories::monitor)
                .toList();
    }

    @Override
    public Optional<RepositoryMonitor> find(long monitorId) {
        return monitors.findById(monitorId).map(SharedToolRepositories::monitor);
    }

    @Override
    public Optional<RepositoryMonitor> find(long workspaceId, long connectionId, long nativeId) {
        return monitors.findOneByWorkspaceIdAndConnectionIdAndNativeId(workspaceId, connectionId, nativeId)
                .map(SharedToolRepositories::monitor);
    }

    @Override
    public Optional<RepositoryMonitor> findAt(long workspaceId, long connectionId, String path) {
        return monitors.findByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCase(workspaceId, connectionId, path)
                .map(SharedToolRepositories::monitor);
    }

    @Override
    @WorkspaceAgnostic(
            "Instance-wide repository exclusion finds monitor identities; withdrawal locks and rechecks each workspace")
    public List<Long> workspacesMonitoring(long providerId, long nativeId) {
        return monitors.findWorkspaceIdsByProviderIdAndNativeId(providerId, nativeId);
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
        return locks.lockProviderId(workspaceId, connectionId).map(providerId -> {
            var monitor = new RepositoryToMonitor();
            monitor.setWorkspaceId(workspaceId);
            monitor.setConnectionId(connectionId);
            monitor.setProviderId(providerId);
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
        monitors.findByIdAndWorkspaceId(monitorId, workspaceId).ifPresent(monitors::delete);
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
    public List<Reach> reachedBySeveral(long workspaceId) {
        return monitors.findShared(workspaceId).stream()
                .map(row -> new Reach(
                        row.getRepositoryId(), row.getNameWithOwner(), row.getConnectionId(), row.getChosen()))
                .toList();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void chooseToAct(long workspaceId, long repositoryId, @Nullable Long connectionId) {
        monitors.clearChosenToAct(workspaceId, repositoryId);
        if (connectionId != null) monitors.chooseToAct(workspaceId, repositoryId, connectionId);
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

    private static RepositoryMonitor monitor(RepositoryToMonitor row) {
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
