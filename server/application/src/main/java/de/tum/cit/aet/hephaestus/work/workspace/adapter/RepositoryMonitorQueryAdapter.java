package de.tum.cit.aet.hephaestus.work.workspace.adapter;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitorQuery;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class RepositoryMonitorQueryAdapter implements RepositoryMonitorQuery {
    private final RepositoryToMonitorRepository monitors;

    @Override
    @WorkspaceAgnostic(
            "Instance-wide repository exclusion finds monitor identities; withdrawal locks and rechecks each workspace")
    public List<Long> workspacesMonitoring(long providerId, long nativeId) {
        return monitors.findWorkspaceIdsByProviderIdAndNativeId(providerId, nativeId);
    }

    @Override
    public List<Long> workspacesMonitoringPath(String nameWithOwner) {
        return monitors.findWorkspaceIdsByNameWithOwner(nameWithOwner);
    }

    @Override
    public List<String> monitoredPaths(long workspaceId, long connectionId) {
        return monitors.findActiveMonitors(workspaceId, connectionId).stream()
                .map(monitor -> monitor.getNameWithOwner())
                .toList();
    }

    @Override
    public Optional<String> monitoredPath(long workspaceId, long connectionId, long nativeId) {
        return monitors.findActiveMonitors(workspaceId, connectionId).stream()
                .filter(monitor -> monitor.getNativeId() == nativeId)
                .map(monitor -> monitor.getNameWithOwner())
                .findFirst();
    }

    @Override
    public List<MonitoredRepository> available(long workspaceId, long connectionId) {
        return monitors.findActiveMonitors(workspaceId, connectionId).stream()
                .filter(monitor -> monitor.getUnavailableSince() == null)
                .map(monitor -> new MonitoredRepository(monitor.getNameWithOwner(), monitor.getNativeId()))
                .toList();
    }

    @Override
    public List<RepositorySettings> repositorySettings(long workspaceId) {
        return monitors.findByWorkspaceId(workspaceId).stream()
                .map(monitor -> new RepositorySettings(monitor.getId(), monitor.getGeneratedPaths()))
                .toList();
    }
}
