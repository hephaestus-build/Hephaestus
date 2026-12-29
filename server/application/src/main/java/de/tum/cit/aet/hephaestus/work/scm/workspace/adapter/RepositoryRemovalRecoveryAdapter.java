package de.tum.cit.aet.hephaestus.work.scm.workspace.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredRepositoryRemovals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.ActiveGitLabStops;
import de.tum.cit.aet.hephaestus.work.scm.workspace.UnusedRepositories;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitorCommands;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitorSources;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitoringChangedEvent;
import de.tum.cit.aet.hephaestus.workspaces.event.RepositoryWithdrawnFromWorkspaceEvent;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Removes a repository from a restored workspace again with the live removal's own writes and events, and with no
 * journal fact, no connection-state guard and no stop receipt check. The workspace lock and the removal lock are not
 * needed: recovery runs with background work off, so nothing else writes.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class RepositoryRemovalRecoveryAdapter implements RestoredRepositoryRemovals {
    private final RepositoryMonitorCommands monitorCommands;
    private final RepositoryMonitorSources monitorSources;
    private final RepositoryRepository repositories;
    private final UnusedRepositories unusedRepositories;
    private final ActiveGitLabStops stops;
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
    public boolean removeStoppedProjectAgain(
            long workspaceId,
            long repositoryId,
            @Nullable Long recordedNativeId,
            @Nullable Long connectionId,
            UUID receipt) {
        Long known = recordedNativeId;
        if (known == null) {
            var repository = repositories.findById(repositoryId);
            if (repository.isPresent()) known = repository.get().getNativeId();
        }
        if (known == null) return false;
        long nativeId = known;
        // The stop, with its receipt spent: the live removal left the project excluded and kept no receipt.
        boolean stopped = connectionId == null
                ? stops.stop(workspaceId, nativeId, null)
                : stops.stopAgain(workspaceId, connectionId, nativeId);
        Long owner = connectionId != null
                ? connectionId
                : stops.find(workspaceId)
                        .map(ActiveGitLabStops.StoppedProjects::connectionId)
                        .orElse(null);
        if (stopped && owner != null) {
            monitorSources
                    .monitorIdOf(workspaceId, owner, nativeId)
                    .ifPresent(monitorId -> removeMonitor(workspaceId, monitorId));
        }
        unindexAndDeleteOrphans(workspaceId, List.of(repositoryId));
        return stopped;
    }

    /** The live removal's own write, events and orphan sweep. */
    private void removeMonitor(long workspaceId, long monitorId) {
        List<Long> repositoryIds = monitorSources.removalRepositoryIds(monitorId);
        monitorCommands.remove(workspaceId, monitorId);
        // Only the workspace's own set drops a monitor: one of another workspace is still there, and keeps its index.
        if (monitorSources.exists(monitorId)) return;
        unindexAndDeleteOrphans(workspaceId, repositoryIds);
    }

    /**
     * The live removal's events and orphan sweep. The event names every repository: its handler removes the index item
     * of this workspace alone, and only where this workspace no longer monitors it, so another workspace keeps its own.
     */
    private void unindexAndDeleteOrphans(long workspaceId, List<Long> repositoryIds) {
        if (!repositoryIds.isEmpty())
            events.publishEvent(new RepositoryMonitoringChangedEvent(workspaceId, repositoryIds));
        repositoryIds.forEach(unusedRepositories::deleteIfUnused);
    }
}
