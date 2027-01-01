package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.contract.ScmMirrorErasedEvent;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.events.RepositoryDeletedInToolEvent;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.ToolStoredRepositories;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.work.spi.MonitoredRepositoriesConfirmedEvent;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitoringChangedEvent;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryStops;
import de.tum.cit.aet.hephaestus.workspaces.event.RepositoryWithdrawnFromWorkspaceEvent;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ScmRepositoryItemLifecycle {
    private final ItemIndexService writer;
    private final StoredWorkReader stored;
    private final ScmRepositoryAccess access;
    private final ScmWorkItemIndex work;
    private final RepositoryStops stops;
    private final Clock clock;

    /** Removing the repository item alone would leave the work under it, with the words it retained. */
    @EventListener
    @Transactional
    public void onWithdrawn(RepositoryWithdrawnFromWorkspaceEvent event) {
        for (long repositoryId : event.repositoryIds()) {
            var source =
                    new ItemIndexService.Source(ScmItemEvents.REPOSITORY.value(), repositoryId, event.connectionId());
            writer.idsOfSources(event.workspaceId(), List.of(source))
                    .keySet()
                    .forEach(itemId -> removeWithWork(event.workspaceId(), itemId, event.connectionId()));
        }
    }

    @EventListener
    @Transactional
    public void onDeletedInTool(RepositoryDeletedInToolEvent event) {
        // An item keeps the native ID only when its repository ends. A stopped GitLab project is still indexed by its
        // row.
        var items = new HashSet<>(writer.idsOfNativeSource(
                event.workspaceId(), ScmItemEvents.REPOSITORY.value(), event.providerId(), event.nativeId()));
        stored.repositoryId(event.providerId(), event.nativeId())
                .ifPresent(repositoryId -> items.addAll(writer.idsOfSources(
                                event.workspaceId(),
                                List.of(new ItemIndexService.Source(ScmItemEvents.REPOSITORY.value(), repositoryId)))
                        .keySet()));
        items.forEach(itemId -> removeWithWork(event.workspaceId(), itemId, event.connectionId()));
    }

    /**
     * The repository first: every writer below it locks it before its own item. The work of a repository that another
     * connection still reads stays.
     *
     * @param connectionId the connection that reads the repository no more, or null for every connection
     */
    private void removeWithWork(long workspaceId, long itemId, @Nullable Long connectionId) {
        if (!disconnect(workspaceId, itemId, connectionId)) return;
        removeBelow(workspaceId, itemId);
    }

    private void removeBelow(long workspaceId, long parentId) {
        for (long child : writer.childIds(workspaceId, parentId)) {
            removeBelow(workspaceId, child);
            writer.remove(workspaceId, child, clock.instant());
        }
    }

    /** The work below keeps its history, so a later deletion in the tool must still find it. */
    private void stop(long workspaceId, long itemId, long repositoryId, @Nullable Long connectionId) {
        if (!disconnect(workspaceId, itemId, connectionId)) return;
        stored.repository(repositoryId)
                .ifPresent(repository ->
                        writer.keepNativeId(workspaceId, itemId, repository.providerId(), repository.nativeId()));
    }

    /** History can keep the import alive after the last monitor ends. Only a monitor keeps the review choice. */
    private boolean disconnect(long workspaceId, long itemId, @Nullable Long connectionId) {
        if (connectionId == null) writer.remove(workspaceId, itemId, clock.instant());
        else if (!writer.disconnect(workspaceId, itemId, connectionId, clock.instant())) {
            stopRetained(workspaceId, itemId);
            return false;
        }
        stops.stopped(workspaceId, itemId);
        return true;
    }

    private void stopRetained(long workspaceId, long itemId) {
        // Serialize the last two stops before checking what the other transaction left behind.
        if (writer.lockIfPresent(workspaceId, itemId).isPresent() && !writer.isMonitored(workspaceId, itemId))
            stops.stopped(workspaceId, itemId);
    }

    /** A disconnected source no longer passes the active monitor lookup. A peer can still use the same mirror. */
    @EventListener
    @Transactional
    public void onMirrorErased(ScmMirrorErasedEvent event) {
        var connectionId = event.connectionId();
        var sources = event.repositoryIds().stream()
                .map(id -> new ItemIndexService.Source(ScmItemEvents.REPOSITORY.value(), id, connectionId))
                .toList();
        writer.idsOfSources(event.workspaceId(), sources)
                .forEach((itemId, source) -> stop(event.workspaceId(), itemId, source.sourceId(), connectionId));
    }

    @EventListener
    @Transactional
    public void onMonitoringChanged(RepositoryMonitoringChangedEvent event) {
        index(event.workspaceId(), event.connectionId(), event.repositoryIds(), event.retainIndex());
    }

    /** The first sync stores the repository after its monitor, so this is where its item appears. */
    @EventListener
    @Transactional
    public void onMonitoringConfirmed(MonitoredRepositoriesConfirmedEvent event) {
        index(event.workspaceId(), event.connectionId(), event.repositoryIds(), false);
    }

    private void index(long workspaceId, long connectionId, List<Long> repositoryIds, boolean retainIndex) {
        var monitored = new ArrayList<StoredRepository>();
        for (long repositoryId : repositoryIds.stream().distinct().sorted().toList()) {
            if (!stored.monitors(workspaceId, connectionId, repositoryId, false)) {
                writer.findOnConnection(workspaceId, connectionId, ScmItemEvents.REPOSITORY.value(), repositoryId)
                        .ifPresent(item -> {
                            if (retainIndex) stopRetained(workspaceId, item.itemId());
                            else stop(workspaceId, item.itemId(), repositoryId, connectionId);
                        });
                continue;
            }
            stored.claimForIndex(repositoryId);
            var repository = access.require(repositoryId);
            // Empty when a removal committed since the check above. It has already unindexed the repository.
            if (!stored.claimReaders(repository, workspaceId)
                    .contains(new ToolStoredRepositories.Reader(workspaceId, connectionId))) continue;
            monitored.add(repository);
        }
        var providers = access.providersFor(monitored);
        for (var repository : monitored) {
            long repositoryId = repository.id();
            try {
                access.authorize(
                        workspaceId,
                        connectionId,
                        repository,
                        Objects.requireNonNull(providers.get(repository.providerId())));
            } catch (ItemCaptureException denied) {
                if (denied.code() == ItemCaptureCode.ITEM_NOT_VISIBLE) continue;
                throw denied;
            }
            var item = writer.importRoot(
                    new ItemRegistration(workspaceId, ScmItemEvents.REPOSITORY, repositoryId, null), connectionId);
            work.reconcile(writer.reconnect(item, connectionId));
        }
    }
}
