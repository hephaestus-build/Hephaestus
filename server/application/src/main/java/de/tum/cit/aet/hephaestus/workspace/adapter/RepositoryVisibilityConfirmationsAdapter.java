package de.tum.cit.aet.hephaestus.workspace.adapter;

import de.tum.cit.aet.hephaestus.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspace.spi.PublicRepositoryVisibility;
import de.tum.cit.aet.hephaestus.workspace.spi.RepositoryVisibilityConfirmations;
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
     * The monitor is found by the repository's name, then must name the same native id. A workspace has one active SCM
     * connection, so the pair names one repository; the monitor records no provider of its own.
     */
    @Override
    public boolean confirmedPublic(long workspaceId, String nameWithOwner, long nativeId) {
        return monitors.findByWorkspaceIdAndNameWithOwner(workspaceId, nameWithOwner)
                .filter(monitor -> Long.valueOf(nativeId).equals(monitor.getNativeId()))
                .map(monitor -> monitors.confirmedPublic(workspaceId, monitor.getId(), visibility.maxAgeSeconds()))
                .orElse(false);
    }
}
