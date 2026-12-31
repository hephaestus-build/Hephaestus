package de.tum.cit.aet.hephaestus.work.scm.workspace.adapter;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredRepositoryRemovals;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnection;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnections;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.ActiveGitLabStops;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.work.scm.workspace.UnusedRepositories;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitoringChangedEvent;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitors;
import de.tum.cit.aet.hephaestus.workspaces.event.RepositoryWithdrawnFromWorkspaceEvent;
import java.util.List;
import java.util.Objects;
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
            long itemId,
            @Nullable Long recordedNativeId,
            @Nullable Long recordedConnectionId) {
        var repository = work.repository(repositoryId).orElse(null);
        Long nativeId = repository == null ? recordedNativeId : Long.valueOf(repository.nativeId());
        if (recordedNativeId != null && !recordedNativeId.equals(nativeId))
            throw new IllegalStateException("The restored repository has a different project ID");

        Long connectionId = importingConnection(workspaceId, repositoryId, itemId, recordedConnectionId);
        // An ended group on the same server is also a possible owner. Never prefer its active peer.
        var candidates = connections.findAll(workspaceId).stream()
                .filter(source -> IntegrationKind.GITLAB.equals(source.kind()))
                .filter(source -> connectionId == null || connectionId == source.connectionId())
                .filter(source -> repository == null
                        || providers
                                .findId(IdentityProviderType.GITLAB, source.serverUrl())
                                .filter(providerId -> providerId == repository.providerId())
                                .isPresent())
                .toList();
        if (nativeId == null
                || candidates.size() != 1
                || (connectionId == null && candidates.getFirst().state() != ConnectionState.ACTIVE)) {
            // A skipped stop is recorded as replayed. A restored monitor could then grant access on its next sync.
            if (isIndexed(workspaceId, repositoryId))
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
            throw new IllegalStateException("The restored GitLab connection could not stop the project");
        monitors.find(workspaceId, owner, nativeId).ifPresent(monitor -> removeMonitor(workspaceId, monitor.id()));
        unindexAndDeleteOrphans(workspaceId, owner, List.of(repositoryId));
        return true;
    }

    private boolean isIndexed(long workspaceId, long repositoryId) {
        var source = new ItemIndexService.Source(ScmItemEvents.REPOSITORY.value(), repositoryId);
        var imports = items.idsOfSources(workspaceId, List.of(source)).keySet();
        return items.findAllIndexed(workspaceId, imports).values().stream().anyMatch(item -> !item.removed());
    }

    private @Nullable Long importingConnection(
            long workspaceId, long repositoryId, long itemId, @Nullable Long recordedConnectionId) {
        var item = items.find(workspaceId, itemId).orElse(null);
        if (item == null) return recordedConnectionId;
        var ref = item.ref();
        if (!ScmItemEvents.REPOSITORY.equals(ref.kind())
                || ref.parentId() != null
                || !Objects.equals(ref.sourceId(), repositoryId))
            throw new IllegalStateException("The restored item does not match the repository");
        // The upgrade retires imports whose connection it cannot prove.
        Long owner = ref.connectionId();
        if (owner == null && item.removed()) return recordedConnectionId;
        if (owner == null
                || !IntegrationKind.GITLAB.name().equals(ref.sourceTool())
                || (recordedConnectionId != null
                        && items.findOnConnection(
                                        workspaceId,
                                        recordedConnectionId,
                                        ref.kind().value(),
                                        repositoryId)
                                .isEmpty()))
            throw new IllegalStateException("The restored item does not match the GitLab connection");
        return recordedConnectionId == null ? onlyReader(workspaceId, ref.kind(), repositoryId) : recordedConnectionId;
    }

    /**
     * A fact of an earlier release names no connection. The item then names it only if no other connection ever read
     * the project: the one that reads it now can be the peer of the one that stopped it.
     */
    private @Nullable Long onlyReader(long workspaceId, ItemKind kind, long repositoryId) {
        var readers = connections.findAll(workspaceId).stream()
                .map(RecordedConnection::connectionId)
                .filter(connectionId -> items.findOnConnection(workspaceId, connectionId, kind.value(), repositoryId)
                        .isPresent())
                .toList();
        return readers.size() == 1 ? readers.getFirst() : null;
    }

    /** The live removal's own write, events and orphan sweep. */
    private void removeMonitor(long workspaceId, long monitorId) {
        var monitor = monitors.find(monitorId).orElse(null);
        if (monitor == null || monitor.workspaceId() != workspaceId) return;
        List<Long> repositoryIds = monitors.removalRepositoryIds(monitorId);
        monitors.remove(workspaceId, monitorId);
        // Only the workspace's own set drops a monitor: one of another workspace is still there, and keeps its index.
        if (monitors.find(monitorId).isPresent()) return;
        unindexAndDeleteOrphans(workspaceId, monitor.connectionId(), repositoryIds);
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
