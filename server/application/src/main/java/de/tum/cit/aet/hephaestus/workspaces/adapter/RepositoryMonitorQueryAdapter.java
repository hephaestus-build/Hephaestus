package de.tum.cit.aet.hephaestus.workspaces.adapter;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositoryMonitorQuery;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class RepositoryMonitorQueryAdapter implements RepositoryMonitorQuery {
    private final RepositoryToMonitorRepository monitors;
    private final WorkspaceRepository workspaces;

    @Override
    @WorkspaceAgnostic(
            "Instance-wide repository exclusion finds monitor identities; withdrawal locks and rechecks each workspace")
    public List<Long> workspacesMonitoring(long nativeId) {
        // Asked per workspace: one query over all of them could not bind the provider of the ID, because a disconnected
        // workspace has none.
        return workspaces.findIds().stream()
                .filter(workspaceId -> monitors.findOneByWorkspaceIdAndNativeId(workspaceId, nativeId)
                        .isPresent())
                .sorted()
                .toList();
    }

    @Override
    public List<Long> workspacesMonitoringPath(String nameWithOwner) {
        return monitors.findWorkspaceIdsByNameWithOwner(nameWithOwner);
    }

    @Override
    public List<MonitoredRepository> available(long workspaceId) {
        return monitors.findByWorkspaceId(workspaceId).stream()
                .filter(monitor -> monitor.getUnavailableSince() == null)
                .map(monitor -> new MonitoredRepository(monitor.getNameWithOwner(), monitor.getNativeId()))
                .toList();
    }
}
