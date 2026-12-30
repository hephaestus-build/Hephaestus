package de.tum.cit.aet.hephaestus.work.scm.workspace.adapter;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredRepositoryRemovals;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnections;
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
    private final RecordedConnections connections;
    private final IdentityProviderLookup providers;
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
        var repository = repositories.findById(repositoryId).orElse(null);
        Long nativeId = recordedNativeId;
        if (repository != null) {
            if (nativeId != null && !nativeId.equals(repository.getNativeId())) return false;
            nativeId = repository.getNativeId();
        }
        if (nativeId == null) return false;

        // Older facts omit the connection. A surviving active peer cannot stand in for a disconnected source.
        var candidates = connections.findAll(workspaceId).stream()
                .filter(source -> IntegrationKind.GITLAB.equals(source.kind()))
                .filter(source -> connectionId == null || connectionId == source.connectionId())
                .filter(source -> repository == null
                        || providers
                                .findId(IdentityProviderType.GITLAB, source.serverUrl())
                                .filter(repository.getProviderId()::equals)
                                .isPresent())
                .toList();
        if (candidates.size() != 1) return false;
        var source = candidates.getFirst();
        long owner = source.connectionId();
        boolean stopped = (connectionId != null || source.state() == ConnectionState.ACTIVE)
                && stops.stopAgain(workspaceId, owner, nativeId);
        if (stopped) {
            monitorSources
                    .monitorIdOf(workspaceId, owner, nativeId)
                    .ifPresent(monitorId -> removeMonitor(workspaceId, monitorId));
        }
        unindexAndDeleteOrphans(workspaceId, owner, List.of(repositoryId));
        return stopped;
    }

    /** The live removal's own write, events and orphan sweep. */
    private void removeMonitor(long workspaceId, long monitorId) {
        var monitor = monitorSources.find(monitorId).orElse(null);
        if (monitor == null || monitor.getWorkspaceId() != workspaceId) return;
        List<Long> repositoryIds = monitorSources.removalRepositoryIds(monitorId);
        monitorCommands.remove(workspaceId, monitorId);
        // Only the workspace's own set drops a monitor: one of another workspace is still there, and keeps its index.
        if (monitorSources.exists(monitorId)) return;
        unindexAndDeleteOrphans(workspaceId, monitor.getConnectionId(), repositoryIds);
    }

    /**
     * The live removal's events and orphan sweep. The event names every repository: its handler removes the index item
     * of this workspace alone, and only where this workspace no longer monitors it, so another workspace keeps its own.
     */
    private void unindexAndDeleteOrphans(long workspaceId, long connectionId, List<Long> repositoryIds) {
        if (!repositoryIds.isEmpty())
            events.publishEvent(new RepositoryMonitoringChangedEvent(workspaceId, connectionId, repositoryIds));
        repositoryIds.forEach(unusedRepositories::deleteIfUnused);
    }
}
