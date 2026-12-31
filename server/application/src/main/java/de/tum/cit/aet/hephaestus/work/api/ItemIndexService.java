package de.tum.cit.aet.hephaestus.work.api;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SourceItems;
import de.tum.cit.aet.hephaestus.connections.connection.SyncConnections;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.item.Item;
import de.tum.cit.aet.hephaestus.work.item.ItemRepository;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventInput;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional
public class ItemIndexService {
    private final ItemRepository repository;
    private final SyncConnections connections;
    private final ItemEventService events;
    private final Clock clock;
    private final SourceItems.DocumentImports documents;
    private final EntityManager entities;

    @Transactional(readOnly = true)
    public Optional<ItemRef> findSource(long workspaceId, String kind, long sourceId) {
        var matches = repository.findSource(workspaceId, kind, sourceId);
        return matches.size() == 1 ? Optional.of(ref(matches.getFirst())) : Optional.empty();
    }

    /** The item of this source if the connection reads it, or read it before it ended. */
    @Transactional(readOnly = true)
    public Optional<ItemRef> findOnConnection(long workspaceId, long connectionId, String kind, long sourceId) {
        return repository
                .findOnConnection(workspaceId, kind, sourceId, connectionId)
                .map(ItemIndexService::ref);
    }

    /**
     * The work that this connection brought and that no other connection reads now. It includes ended work, also after
     * the adapter or its mirror is gone.
     */
    @Transactional(readOnly = true)
    public List<Long> imports(WorkspaceConnectionRef source) {
        return repository.importedIds(
                source.workspaceId(), source.connectionId(), source.kind().name());
    }

    @Transactional(readOnly = true)
    public List<Long> documentImports(WorkspaceConnectionRef source, Collection<Long> ids) {
        if (ids.isEmpty()) return List.of();
        return repository.importedIds(
                source.workspaceId(),
                source.connectionId(),
                source.kind().name(),
                ItemKind.DOCUMENT,
                ids.toArray(Long[]::new));
    }

    /** A shared mirror can be erased across all its imports. Adapter-local rows name their connection. */
    public record Source(
            String kind, long sourceId, @Nullable Long connectionId) {
        public Source(String kind, long sourceId) {
            this(kind, sourceId, null);
        }
    }

    /**
     * Each item ID and its source, including all earlier imports of the same mirror row. A source that the
     * workspace has not indexed is absent. The kind and the workspace bind each match, so a source id of another kind or
     * workspace never matches. A removed item keeps its source id so an erasure can still find its results.
     */
    @Transactional(readOnly = true)
    public Map<Long, Source> idsOfSources(long workspaceId, Collection<Source> sources) {
        if (sources.isEmpty()) return Map.of();
        var kinds = sources.stream().map(Source::kind).distinct().toList();
        var sourceIds = sources.stream().map(Source::sourceId).distinct().toList();
        var wanted = Set.copyOf(sources);
        var ids = new HashMap<Long, Source>();
        // The read takes every pair of the kinds and the source ids; only the pairs that were asked for count.
        for (var row : repository.findSources(workspaceId, kinds, sourceIds.toArray(Long[]::new))) {
            var source = new Source(row.getKind(), row.getSourceId(), row.getConnectionId());
            if (ItemKind.DOCUMENT.equals(row.getKind()) && row.getConnectionId() == null) continue;
            if (wanted.contains(source)) {
                ids.put(row.getId(), source);
            } else {
                var shared = new Source(row.getKind(), row.getSourceId());
                if (!ItemKind.DOCUMENT.equals(row.getKind()) && wanted.contains(shared)) ids.put(row.getId(), shared);
            }
        }
        return Map.copyOf(ids);
    }

    /** The workspace's items among {@code itemIds}, keyed by id; an unknown id is absent. */
    @Transactional(readOnly = true)
    public Map<Long, ItemRef> findAll(long workspaceId, Collection<Long> itemIds) {
        var found = new HashMap<Long, ItemRef>();
        repository
                .findByWorkspaceIdAndIdIn(workspaceId, List.copyOf(itemIds))
                .forEach(item -> found.put(item.getId(), ref(item)));
        return Map.copyOf(found);
    }

    /**
     * The path of each of the workspace's items among {@code itemIds}, keyed by id, in one read that takes any number of
     * ids. An item without a path has the empty path, and an unknown id is absent.
     */
    @Transactional(readOnly = true)
    public Map<Long, String> paths(long workspaceId, Collection<Long> itemIds) {
        if (itemIds.isEmpty()) return Map.of();
        var paths = new HashMap<Long, String>();
        repository
                .paths(workspaceId, itemIds.toArray(Long[]::new))
                .forEach(row -> paths.put(row.getId(), row.getPath()));
        return paths;
    }

    /** {@link #find} of many items in one read, keyed by id; an unknown id is absent. */
    @Transactional(readOnly = true)
    public Map<Long, IndexedItem> findAllIndexed(long workspaceId, Collection<Long> itemIds) {
        var found = new HashMap<Long, IndexedItem>();
        repository
                .findByWorkspaceIdAndIdIn(workspaceId, List.copyOf(itemIds))
                .forEach(item -> found.put(
                        item.getId(), new IndexedItem(ref(item), item.getRemovedAt() != null, item.getConnectionId())));
        return Map.copyOf(found);
    }

    /** The workspace's item, removed or not. */
    @Transactional(readOnly = true)
    public Optional<IndexedItem> find(long workspaceId, long itemId) {
        return repository
                .findByIdAndWorkspaceId(itemId, workspaceId)
                .map(item -> new IndexedItem(ref(item), item.getRemovedAt() != null, item.getConnectionId()));
    }

    public record IndexedItem(
            ItemRef ref, boolean removed, @Nullable Long connectionId) {}

    /** The ids of the workspace's items directly below {@code parentId}, removed or not. */
    @Transactional(readOnly = true)
    public List<Long> childIds(long workspaceId, long parentId) {
        return repository.findByWorkspaceIdAndParentId(workspaceId, parentId).stream()
                .map(Item::getId)
                .toList();
    }

    /** Workspaces whose item of one of these sources, or any item below it, is live. */
    @WorkspaceAgnostic(
            "Instance-wide repository exclusion finds the workspaces that hold its work; each withdraws under its own lock")
    @Transactional(readOnly = true)
    public List<Long> workspacesHoldingSources(String kind, Collection<Long> sourceIds) {
        return sourceIds.isEmpty()
                ? List.of()
                : repository.findWorkspaceIdsHoldingSources(kind, sourceIds.toArray(Long[]::new));
    }

    /** Workspaces with an item of one of these kinds and sources, also a removed one. */
    @WorkspaceAgnostic(
            "A person's erasure finds the workspaces of the person's sources; their source ids bound the read")
    @Transactional(readOnly = true)
    public List<Long> workspacesWithSources(Collection<String> kinds, Collection<Long> sourceIds) {
        if (kinds.isEmpty() || sourceIds.isEmpty()) return List.of();
        var documentItems =
                kinds.contains(ItemKind.DOCUMENT) ? documents.itemIds(sourceIds).toArray(Long[]::new) : new Long[0];
        return repository.findWorkspaceIdsWithSources(kinds, sourceIds.toArray(Long[]::new), documentItems);
    }

    /** Work under an import is read through the connections of the import. */
    public ItemRef upsert(ItemRegistration registration) {
        Long parentId = registration.parentId();
        if (parentId == null) return register(registration, null);
        var parent = repository
                .findByIdAndWorkspaceId(parentId, registration.workspaceId())
                .orElseThrow(() -> new IllegalArgumentException("Parent item does not belong to the workspace"));
        return register(registration, parent.getSourceTool());
    }

    /**
     * Registers an import, and that this connection reads it. An import that ended stays ended: {@link #reconnect}
     * brings it back.
     */
    public ItemRef importRoot(ItemRegistration registration, long connectionId) {
        if (registration.parentId() != null) throw new IllegalArgumentException("An imported root has no parent");
        // The caller checks the grant. An import can still name a closed connection during erasure.
        var source = connections
                .findForSync(registration.workspaceId(), connectionId)
                .orElseThrow(() -> new IllegalArgumentException("Connection does not belong to the workspace"));
        var item = register(registration, source.kind().name());
        var stored = repository
                .findByIdAndWorkspaceId(item.itemId(), item.workspaceId())
                .orElseThrow();
        return stored.getRemovedAt() == null ? connected(stored, connectionId) : item;
    }

    /** The connection reads this import again. If it had ended, it comes back with the work under it. */
    public ItemRef reconnect(ItemRef root, long connectionId) {
        return connected(
                repository
                        .findByIdAndWorkspaceId(root.itemId(), root.workspaceId())
                        .orElseThrow(),
                connectionId);
    }

    private ItemRef connected(Item item, long connectionId) {
        if (repository.connect(item.getWorkspaceId(), item.getId(), connectionId)) {
            repository.refresh(item.getWorkspaceId(), item.getId());
            entities.refresh(item);
        }
        return ref(item);
    }

    /**
     * The connection reads this import no more. If no other connection reads it, it ends as {@link #remove} ends it.
     *
     * @return whether the import has ended, now or before
     */
    public boolean disconnect(long workspaceId, long itemId, long connectionId, Instant at) {
        boolean disconnected = repository.disconnect(workspaceId, itemId, connectionId, at);
        var item = repository.findByIdAndWorkspaceId(itemId, workspaceId).orElse(null);
        if (item == null) return false;
        if (disconnected) entities.refresh(item);
        boolean ended = item.getRemovedAt() != null;
        if (disconnected && ended) events.forgetEvidence(workspaceId, itemId);
        return ended;
    }

    private ItemRef register(ItemRegistration registration, @Nullable String sourceTool) {
        Long parentId = registration.parentId();
        boolean added = repository.insertIfAbsent(registration, sourceTool, clock.instant()) == 1;
        Long sourceId = registration.sourceId();
        Item item = sourceId != null
                ? repository
                        .findBySource(
                                registration.workspaceId(), registration.kind().value(), sourceId, sourceTool)
                        .orElseThrow()
                : repository
                        .findByWorkspaceIdAndParentIdAndPath(
                                registration.workspaceId(),
                                Objects.requireNonNull(parentId),
                                Objects.requireNonNull(registration.path()))
                        .orElseThrow();
        if (!Objects.equals(item.getSourceTool(), sourceTool)
                || !item.getKind().equals(registration.kind())
                || !Objects.equals(item.getParentId(), parentId))
            throw new IllegalArgumentException("Item identity and parent are immutable");
        if (added) repository.refresh(registration.workspaceId(), item.getId());
        return ref(item);
    }

    /** Holds the workspace item lock until the caller transaction ends. Requires an active transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    public ItemRef lock(long workspaceId, long itemId) {
        return repository
                .lockByIdAndWorkspaceId(itemId, workspaceId)
                .map(ItemIndexService::ref)
                .orElseThrow(() -> new IllegalArgumentException("Item does not belong to the workspace"));
    }

    /** Late publications of a purged item have no work to lock. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<ItemKind> lockIfPresent(long workspaceId, long itemId) {
        return repository.lockByIdAndWorkspaceId(itemId, workspaceId).map(Item::getKind);
    }

    public UUID record(ItemEventInput event) {
        return events.record(event);
    }

    public boolean remove(long workspaceId, long itemId, Instant at) {
        boolean removed = repository.remove(workspaceId, itemId, at);
        // A removed item keeps its occasions' audit facts, not the words and people they retained.
        if (removed) events.forgetEvidence(workspaceId, itemId);
        return removed;
    }

    /**
     * Brings the items of these sources up to date in each workspace: what lists show of them, and their people. A tool
     * calls it after each change of its stored work, in the same transaction and before {@link #lock}.
     */
    @WorkspaceAgnostic("One stored source has an item in each workspace that imports it, and each shows the same words")
    @Transactional(propagation = Propagation.MANDATORY)
    public void refresh(ItemKind kind, Collection<Long> sourceIds) {
        if (!sourceIds.isEmpty()) repository.refreshSources(kind.value(), sourceIds.toArray(Long[]::new));
    }

    /** Keeps the source's ID in its tool with the item, for {@link #idsOfNativeSource} once the source row is gone. */
    public void keepNativeId(long workspaceId, long itemId, long providerId, long nativeId) {
        repository.keepNativeId(workspaceId, itemId, providerId, nativeId);
    }

    /** The ids of the workspace's items that kept this native ID, removed or not. */
    @Transactional(readOnly = true)
    public List<Long> idsOfNativeSource(long workspaceId, String kind, long providerId, long nativeId) {
        return repository.findIdsByNativeId(workspaceId, kind, providerId, nativeId);
    }

    public boolean restore(long workspaceId, long itemId) {
        return repository.restore(workspaceId, itemId);
    }

    public static ItemRef ref(Item item) {
        return new ItemRef(
                item.getWorkspaceId(),
                item.getId(),
                item.getKind(),
                item.getSourceId(),
                item.getParentId(),
                item.getPath(),
                item.getConnectionId(),
                item.getSourceTool());
    }
}
