package de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.adapter;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.RecordedConnections;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemQueryRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.ProjectStops;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.UnusedRepositories;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RemovedRepositoryWork;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryMonitoringChangedEvent;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryMonitors;
import de.tum.cit.aet.hephaestus.organizations.workspaces.event.RepositoryWithdrawnFromWorkspaceEvent;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredRepositoryRemovals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Removes a repository from a restored workspace again with the live removal's own writes and events, and with no
 * journal fact or stop receipt check. Recovery runs with background work off, so no other writer needs the workspace
 * or removal lock.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class RepositoryRemovalRecoveryAdapter implements RestoredRepositoryRemovals {
    private final RepositoryMonitors monitors;
    private final StoredWorkReader work;
    private final ItemIndexService items;
    private final ScmItemQueryRepository places;
    private final UnusedRepositories unusedRepositories;
    private final ProjectStops stops;
    private final RecordedConnections connections;
    private final IdentityProviderLookup providers;
    private final RemovedRepositoryWork derived;
    private final ApplicationEventPublisher events;

    @Override
    @Transactional
    public void removeMonitorAgain(long workspaceId, long monitorId, @Nullable Instant copiesErasedThrough) {
        removeMonitor(workspaceId, monitorId, copiesErasedThrough);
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
            long itemId,
            @Nullable Long recordedNativeId,
            @Nullable Long recordedConnectionId,
            @Nullable Instant copiesErasedThrough) {
        var repository = work.repository(repositoryId).orElse(null);
        Long nativeId = repository == null ? recordedNativeId : Long.valueOf(repository.nativeId());
        if (recordedNativeId != null && !recordedNativeId.equals(nativeId))
            throw new IllegalStateException("The restored repository has a different project ID");

        Long connectionId = importingConnection(workspaceId, repositoryId, itemId, recordedConnectionId);
        // An ended group on the same server is also a possible owner. Never prefer its active peer.
        var candidates = connections.findAll(workspaceId).stream()
                .filter(source -> stops.kind().equals(source.kind()))
                .filter(source -> connectionId == null || connectionId == source.connectionId())
                .filter(source -> repository == null
                        || providers
                                .findId(source.kind().scmProviderType(), source.serverUrl())
                                .filter(serverId -> serverId == repository.serverId())
                                .isPresent())
                .toList();
        if (nativeId == null
                || candidates.size() != 1
                || (connectionId == null && candidates.getFirst().state() != ConnectionState.ACTIVE)) {
            // A skipped stop is recorded as replayed. A restored monitor could then grant access on its next sync.
            if (places.holdsRepository(workspaceId, repositoryId))
                throw new IllegalStateException("The workspace still indexes a project with an unresolved stop");
            if (nativeId != null) {
                for (var source : candidates) {
                    if (monitors.find(workspaceId, source.connectionId(), nativeId)
                            .isPresent())
                        throw new IllegalStateException(
                                "The workspace still monitors a project with an unresolved stop");
                }
            }
            return false;
        }
        long owner = candidates.getFirst().connectionId();
        if (!stops.stopAgain(workspaceId, owner, nativeId))
            throw new IllegalStateException("The restored connection could not stop the project");
        monitors.find(workspaceId, owner, nativeId)
                .ifPresent(monitor -> removeMonitor(workspaceId, monitor.id(), copiesErasedThrough));
        unindexAndDeleteOrphans(workspaceId, owner, List.of(repositoryId), copiesErasedThrough);
        return true;
    }

    private @Nullable Long importingConnection(
            long workspaceId, long repositoryId, long itemId, @Nullable Long recordedConnectionId) {
        var item = items.find(workspaceId, itemId).orElse(null);
        if (item == null) return recordedConnectionId;
        var ref = item.ref();
        if (!ref.kind().equals(stops.projectKind()))
            throw new IllegalStateException("Expected a project from the host that recorded the stop");
        if (item.removed()) return recordedConnectionId;
        var owners = places.roots(workspaceId, recordedConnectionId, new Long[] {repositoryId});
        if (owners.size() != 1 || owners.getFirst().itemId() != itemId)
            throw new IllegalStateException("The selected project does not match the recorded removal");
        return owners.getFirst().connectionId();
    }

    /** The live removal's own write, events and orphan sweep. */
    private void removeMonitor(long workspaceId, long monitorId, @Nullable Instant copiesErasedThrough) {
        var monitor = monitors.find(monitorId).orElse(null);
        if (monitor == null || monitor.workspaceId() != workspaceId) return;
        List<Long> repositoryIds = monitors.removalRepositoryIds(monitorId);
        monitors.remove(workspaceId, monitorId);
        // Only the workspace's own set drops a monitor: one of another workspace is still there, and keeps its index.
        if (monitors.find(monitorId).isPresent()) return;
        unindexAndDeleteOrphans(workspaceId, monitor.connectionId(), repositoryIds, copiesErasedThrough);
    }

    /**
     * The live removal's events and orphan sweep. The event names every repository: its handler removes the index item
     * of this workspace alone, and only where this workspace no longer monitors it, so another workspace keeps its own.
     */
    private void unindexAndDeleteOrphans(
            long workspaceId, long connectionId, List<Long> repositoryIds, @Nullable Instant copiesErasedThrough) {
        // The unindexing takes the connection off the work, and this finds the work by it.
        if (copiesErasedThrough != null)
            derived.eraseAgain(workspaceId, connectionId, repositoryIds, copiesErasedThrough);
        if (!repositoryIds.isEmpty())
            events.publishEvent(new RepositoryMonitoringChangedEvent(workspaceId, connectionId, repositoryIds));
        repositoryIds.forEach(unusedRepositories::deleteIfUnused);
    }
}
