package de.tum.cit.aet.hephaestus.integration.scm.workspace.adapter;

import de.tum.cit.aet.hephaestus.core.event.RepositoryMonitoringChangedEvent;
import de.tum.cit.aet.hephaestus.core.event.RepositoryWithdrawnFromWorkspaceEvent;
import de.tum.cit.aet.hephaestus.core.privacy.spi.RestoredRepositoryRemovals;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.integration.scm.workspace.WorkspaceRepositoryMonitorService;
import de.tum.cit.aet.hephaestus.workspace.spi.RepositoryMonitorCommands;
import de.tum.cit.aet.hephaestus.workspace.spi.RepositoryMonitorSources;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Removes a repository from a restored workspace again with the live removal's own writes and events, and with no
 * journal fact, no connection-state guard and no stop receipt check. The workspace lock is not needed: recovery runs
 * with background work off, so nothing else writes.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class RepositoryRemovalRecoveryAdapter implements RestoredRepositoryRemovals {
    private final RepositoryMonitorCommands monitorCommands;
    private final RepositoryMonitorSources monitorSources;
    private final RepositoryRepository repositories;
    private final WorkspaceRepositoryMonitorService monitorService;
    private final ConnectionService connections;
    private final ApplicationEventPublisher events;

    @Override
    @Transactional
    public void removeMonitorAgain(long workspaceId, long monitorId) {
        removeMonitor(workspaceId, monitorId);
    }

    @Override
    @Transactional
    public void removeKeptWorkAgain(long workspaceId, long repositoryId) {
        events.publishEvent(new RepositoryWithdrawnFromWorkspaceEvent(workspaceId, List.of(repositoryId)));
    }

    @Override
    @Transactional
    public void removeStoppedProjectAgain(long workspaceId, long repositoryId, UUID receipt) {
        var repository = repositories.findById(repositoryId);
        if (repository.isEmpty()) return;
        long nativeId = Objects.requireNonNull(repository.get().getNativeId());
        // The stop, with its receipt spent: the live removal left the project excluded and kept no receipt.
        connections.updateGitLabProjectExclusions(
                workspaceId, exclusions -> exclusions.stop(nativeId, receipt).withoutStopReceipt(nativeId));
        monitorSources.monitorIdOf(workspaceId, nativeId).ifPresent(monitorId -> removeMonitor(workspaceId, monitorId));
        unindexAndDeleteOrphans(workspaceId, List.of(repositoryId));
    }

    /** The live removal's own write, events and orphan sweep. */
    private void removeMonitor(long workspaceId, long monitorId) {
        List<Long> repositoryIds = monitorSources.sourceRepositoryIds(monitorId);
        monitorCommands.remove(workspaceId, monitorId);
        // Only the workspace's own set drops a monitor: one of another workspace is still there, and keeps its index.
        if (monitorSources.exists(monitorId)) return;
        unindexAndDeleteOrphans(workspaceId, repositoryIds);
    }

    /** The live removal's events and orphan sweep. A repository that another monitor still reads keeps its index. */
    private void unindexAndDeleteOrphans(long workspaceId, List<Long> repositoryIds) {
        List<Long> unmonitored = repositoryIds.stream()
                .filter(repositoryId -> monitorSources.countForRepository(repositoryId) == 0)
                .toList();
        if (!unmonitored.isEmpty()) events.publishEvent(new RepositoryMonitoringChangedEvent(workspaceId, unmonitored));
        repositoryIds.forEach(monitorService::deleteRepositoryIfOrphaned);
    }
}
