package de.tum.cit.aet.hephaestus.work.workspace.adapter;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks.RepositorySourceLocks;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitorCommands;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitorSources;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReaders.PublicProofs;
import de.tum.cit.aet.hephaestus.work.spi.WorkspaceRepositoryMonitors;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.SyncedWorkspaces;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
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
    public List<RepositoryToMonitor> monitorsOf(long workspaceId, long connectionId, long nativeId) {
        return monitors.findByWorkspaceIdAndConnectionIdAndNativeId(workspaceId, connectionId, nativeId);
    }

    @Override
    public Optional<RepositoryToMonitor> monitorOf(long workspaceId, long connectionId, long nativeId) {
        return monitors.findOneByWorkspaceIdAndConnectionIdAndNativeId(workspaceId, connectionId, nativeId);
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
}
