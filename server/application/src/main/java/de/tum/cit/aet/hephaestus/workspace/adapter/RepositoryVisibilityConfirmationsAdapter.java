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

    @Override
    public boolean confirmedPublic(long workspaceId, String nameWithOwner, long nativeId) {
        return monitors.confirmedPublic(workspaceId, nameWithOwner, nativeId, visibility.maxAgeSeconds());
    }
}
