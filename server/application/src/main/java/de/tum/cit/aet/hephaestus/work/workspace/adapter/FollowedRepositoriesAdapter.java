package de.tum.cit.aet.hephaestus.work.workspace.adapter;

import de.tum.cit.aet.hephaestus.actions.spi.FollowedRepositories;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitor;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitors;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class FollowedRepositoriesAdapter implements FollowedRepositories {
    private final RepositoryMonitors monitors;

    @Override
    public Optional<String> path(long workspaceId, long connectionId, long nativeId) {
        return monitors.find(workspaceId, connectionId, nativeId).map(RepositoryMonitor::path);
    }
}
