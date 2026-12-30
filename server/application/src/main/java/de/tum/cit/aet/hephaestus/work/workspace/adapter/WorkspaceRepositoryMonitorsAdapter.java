package de.tum.cit.aet.hephaestus.work.workspace.adapter;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks.RepositorySourceLocks;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitorCommands;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitorSources;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadersProvider.PublicProofs;
import de.tum.cit.aet.hephaestus.work.spi.WorkspaceRepositoryMonitors;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.SyncedWorkspaces;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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
public class WorkspaceRepositoryMonitorsAdapter
        implements WorkspaceRepositoryMonitors, RepositoryMonitorSources, RepositoryMonitorCommands, PublicProofs {
    private final RepositoryToMonitorRepository monitors;
    private final SyncedWorkspaces workspaces;
    private final RepositorySourceLocks locks;

    @Override
    public List<RepositoryToMonitor> monitors(long workspaceId) {
        return monitors.findByWorkspaceId(workspaceId);
    }

    @Override
    public Set<Long> monitoredNativeIds(long workspaceId, long connectionId) {
        return monitors.findActiveMonitors(workspaceId, connectionId).stream()
                .map(RepositoryToMonitor::getNativeId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
    }

    @Override
    public List<String> monitoredNames(long workspaceId, long connectionId, Set<Long> nativeIds) {
        return monitors.findActiveMonitors(workspaceId, connectionId).stream()
                .filter(monitor -> nativeIds.contains(monitor.getNativeId()))
                .map(RepositoryToMonitor::getNameWithOwner)
                .sorted()
                .toList();
    }

    @Override
    public List<RepositoryToMonitor> monitorsOf(long workspaceId, long connectionId, long nativeId) {
        return monitors.findByWorkspaceIdAndConnectionIdAndNativeId(workspaceId, connectionId, nativeId);
    }

    @Override
    public List<RepositoryToMonitor> monitorsOfRepository(long workspaceId, long repositoryId) {
        return monitors.findByWorkspaceIdAndSourceRepositoryId(workspaceId, repositoryId);
    }

    @Override
    public boolean monitorsPath(long workspaceId, long connectionId, String nameWithOwner) {
        return monitors.existsByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCase(
                workspaceId, connectionId, nameWithOwner);
    }

    @Override
    public boolean monitorsPathElsewhere(
            long workspaceId, long connectionId, String nameWithOwner, long exceptMonitorId) {
        return monitors.existsByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCaseAndIdNot(
                workspaceId, connectionId, nameWithOwner, exceptMonitorId);
    }

    @Override
    public Optional<RepositoryToMonitor> monitorOf(long workspaceId, long connectionId, long nativeId) {
        return monitors.findOneByWorkspaceIdAndConnectionIdAndNativeId(workspaceId, connectionId, nativeId);
    }

    @Override
    public Optional<Long> monitorIdOf(long workspaceId, long connectionId, long nativeId) {
        return monitorOf(workspaceId, connectionId, nativeId).map(RepositoryToMonitor::getId);
    }

    @Override
    public Optional<RepositoryToMonitor> monitorAt(long workspaceId, long connectionId, String nameWithOwner) {
        return monitors.findByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCase(
                workspaceId, connectionId, nameWithOwner);
    }

    @Override
    public long countForRepository(long repositoryId) {
        return monitors.countForRepository(repositoryId);
    }

    @Override
    public List<Long> workspaceSourceRepositoryIds(long workspaceId) {
        return monitors.findSourceRepositoryIds(workspaceId);
    }

    @Override
    public Optional<RepositoryToMonitor> find(long monitorId) {
        return monitors.findById(monitorId);
    }

    @Override
    public boolean exists(long monitorId) {
        return monitors.existsById(monitorId);
    }

    @Override
    public List<Long> workspacesWithPublicProof(long providerId, long nativeId) {
        return monitors.findWorkspaceIdsWithPublicProof(providerId, nativeId);
    }

    @Override
    public List<Long> sourceRepositoryIds(long monitorId) {
        return monitors.findSourceRepositoryIdsOfMonitor(monitorId);
    }

    @Override
    public List<Long> removalRepositoryIds(long monitorId) {
        return monitors.findSourceRepositoryIdsForRemoval(monitorId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public RepositoryToMonitor add(long workspaceId, long connectionId, String nameWithOwner, long nativeId) {
        var monitor = new RepositoryToMonitor();
        monitor.setNameWithOwner(nameWithOwner);
        monitor.setNativeId(nativeId);
        if (workspaces.find(workspaceId).isEmpty()) throw new EntityNotFoundException("Workspace", workspaceId);
        monitor.setWorkspaceId(workspaceId);
        long providerId = locks.lockProviderId(workspaceId, connectionId)
                .orElseThrow(() -> new EntityNotFoundException("Repository source", connectionId));
        monitor.setConnectionId(connectionId);
        monitor.setProviderId(providerId);
        return monitors.saveAndFlush(monitor);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void rename(long workspaceId, long monitorId, String nameWithOwner) {
        var monitor = monitors.findByWorkspaceId(workspaceId).stream()
                .filter(found -> found.getId() == monitorId)
                .findFirst()
                .orElseThrow();
        monitor.setNameWithOwner(nameWithOwner);
        monitors.saveAndFlush(monitor);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void remove(long workspaceId, long monitorId) {
        monitors.deleteAll(monitors.findByWorkspaceId(workspaceId).stream()
                .filter(monitor -> monitor.getId() == monitorId)
                .toList());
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
    public void patchGeneratedPaths(long workspaceId, Map<Long, List<String>> paths) {
        if (paths.isEmpty()) return;
        for (var monitor : monitors.lockForGeneratedPaths(workspaceId, paths.keySet())) {
            var patterns = paths.get(monitor.getId());
            if (patterns != null) monitor.setGeneratedPaths(patterns);
        }
    }
}
