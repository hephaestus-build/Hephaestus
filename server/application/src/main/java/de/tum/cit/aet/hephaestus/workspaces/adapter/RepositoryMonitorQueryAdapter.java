package de.tum.cit.aet.hephaestus.workspaces.adapter;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositoryMonitorQuery;
import java.util.List;
import java.util.Objects;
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
    public List<MonitorRef> findByNameIgnoringCase(String nameWithOwner) {
        return monitors.findAllWithWorkspaceByNameIgnoringCase(nameWithOwner).stream()
                .map(monitor -> new MonitorRef(
                        Objects.requireNonNull(monitor.getWorkspace()).getId(), monitor.getId()))
                .toList();
    }

    @Override
    public List<MonitoredRepository> available(long workspaceId) {
        return monitors.findByWorkspaceId(workspaceId).stream()
                .filter(monitor -> monitor.getUnavailableSince() == null)
                .map(monitor -> new MonitoredRepository(monitor.getNameWithOwner(), monitor.getNativeId()))
                .toList();
    }
}
