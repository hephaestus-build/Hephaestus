package de.tum.cit.aet.hephaestus.workspaces.adapter;

import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.PublicRepositoryVisibility;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositoryVisibilityConfirmations;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
@Transactional(readOnly = true)
class RepositoryVisibilityConfirmationsAdapter implements RepositoryVisibilityConfirmations {
    private final RepositoryToMonitorRepository monitors;
    private final PublicRepositoryVisibility visibility;

    /**
     * The monitor is found by the repository's provider-stable id, so a rename on the provider keeps its confirmation. A
     * workspace has one active SCM connection, so the id names one repository; the monitor records no provider of its own.
     */
    @Override
    public boolean confirmedPublic(long workspaceId, long nativeId) {
        return monitors.findOneByWorkspaceIdAndNativeId(workspaceId, nativeId)
                .map(monitor -> monitors.confirmedPublic(workspaceId, monitor.getId(), visibility.maxAgeSeconds()))
                .orElse(false);
    }

    @Override
    public List<AvailableMonitor> availableMonitors(long workspaceId) {
        return monitors.findAvailable(workspaceId, visibility.maxAgeSeconds()).stream()
                .map(monitor -> new AvailableMonitor(monitor.getNativeId(), monitor.getConfirmedPublic()))
                .toList();
    }
}
