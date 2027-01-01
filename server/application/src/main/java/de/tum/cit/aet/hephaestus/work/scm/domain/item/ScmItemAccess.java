package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredRevision;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemLabel;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.LongFunction;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class ScmItemAccess {
    private final ItemIndexService items;
    private final ScmItemRows rows;
    private final ScmItemQueryRepository selections;

    public Optional<Long> selectedRow(ItemRef item) {
        var connection = item.connectionId();
        if (connection == null) return Optional.empty();
        return item.kind().isRepository()
                ? selections.repositoryRow(item.workspaceId(), connection, item.itemId())
                : selections.workRow(
                        item.workspaceId(),
                        connection,
                        item.itemId(),
                        item.kind().value());
    }

    public long rowId(ItemRef item) {
        return selectedRow(item).orElseThrow(ScmItemAccess::invisible);
    }

    private final StoredWorkReader stored;
    private final IntegrationManifestRegistry manifests;
    private final ItemDescriptorRegistry descriptors;

    public void requireAll(long workspaceId, Collection<ItemRef> refs) {
        if (refs.isEmpty()) return;
        var ids = refs.stream().map(ItemRef::itemId).distinct().toList();
        var actual = items.findAll(workspaceId, ids);
        for (var ref : refs)
            if (ref.workspaceId() != workspaceId || !ref.equals(actual.get(ref.itemId())))
                throw new ItemCaptureException(
                        ItemCaptureCode.ITEM_NOT_VISIBLE, "Item reference does not match its workspace identity");
    }

    /**
     * The version fields of an issue or a pull request of {@code kind}, without loading the work; empty for another kind
     * or a row of another type.
     */
    public Optional<StoredRevision> work(ItemKind kind, long sourceId) {
        if (!kind.equals(ScmItemEvents.PULL_REQUEST) && !kind.equals(ScmItemEvents.ISSUE)) return Optional.empty();
        return stored.revision(sourceId).filter(work -> work.change() == kind.equals(ScmItemEvents.PULL_REQUEST));
    }

    /**
     * The item as the index has it. An item of another workspace, a removed one, and one whose connection has ended are
     * not visible, and no stored work is read for them. {@link ScmRepositoryAccess} decides about the repository.
     */
    public ItemRef require(ItemRef item) {
        return require(item, stored(item.workspaceId()));
    }

    /** {@link #require} against {@code stored}, which answers as {@link ItemIndexService#find} of the workspace does. */
    public ItemRef require(ItemRef item, LongFunction<Optional<ItemIndexService.IndexedItem>> stored) {
        var indexed = stored.apply(item.itemId())
                .filter(found -> !found.removed())
                .orElseThrow(() -> new ItemCaptureException(
                        ItemCaptureCode.ITEM_NOT_VISIBLE, "Item is unavailable in this workspace"));
        if (!indexed.ref().equals(item))
            throw new ItemCaptureException(
                    ItemCaptureCode.ITEM_NOT_VISIBLE, "Item reference does not match its workspace identity");
        if (item.connectionId() == null || selectedRow(item).isEmpty())
            throw new ItemCaptureException(ItemCaptureCode.ITEM_NOT_VISIBLE, "SCM connection is unavailable");
        return indexed.ref();
    }

    public Optional<ItemRef> find(long workspaceId, long itemId) {
        return find(itemId, stored(workspaceId));
    }

    /** The item of one stored work that came through this connection; empty when it is removed. */
    Optional<ItemRef> findOnConnection(long workspaceId, long connectionId, ItemKind kind, long sourceId) {
        return selections
                .work(workspaceId, connectionId, List.of(kind.value()), sourceId)
                .map(ScmItemQueryRepository.Selection::item);
    }

    private static Optional<ItemRef> find(long itemId, LongFunction<Optional<ItemIndexService.IndexedItem>> stored) {
        return stored.apply(itemId).filter(item -> !item.removed()).map(ItemIndexService.IndexedItem::ref);
    }

    private LongFunction<Optional<ItemIndexService.IndexedItem>> stored(long workspaceId) {
        return itemId -> items.find(workspaceId, itemId);
    }

    /**
     * The item's parent of {@code kind}. A parent that is missing, gone or of another kind makes the item not visible:
     * no read can be authorized through it. An item without a parent is not visible either, never a crash. A removed
     * parent says nothing about the item itself: a repository that the workspace stopped monitoring keeps its pull
     * requests, so only the item's own removal is {@link ItemCaptureCode#ITEM_REMOVED}.
     */
    public ItemRef parent(ItemRef item, ItemKind kind) {
        return parent(item, kind, stored(item.workspaceId()));
    }

    /** {@link #parent} against {@code stored}, as {@link #require} reads it. */
    public ItemRef parent(ItemRef item, ItemKind kind, LongFunction<Optional<ItemIndexService.IndexedItem>> stored) {
        try {
            return findParent(item, kind, stored)
                    .orElseThrow(() ->
                            new ItemCaptureException(ItemCaptureCode.ITEM_NOT_VISIBLE, "Parent item is unavailable"));
        } catch (ItemCaptureException removed) {
            if (removed.code() != ItemCaptureCode.ITEM_REMOVED) throw removed;
            throw new ItemCaptureException(ItemCaptureCode.ITEM_NOT_VISIBLE, "Parent item has been removed", removed);
        }
    }

    Optional<ItemRef> findParent(ItemRef item, ItemKind kind) {
        return findParent(item, kind, stored(item.workspaceId()));
    }

    private Optional<ItemRef> findParent(
            ItemRef item, ItemKind kind, LongFunction<Optional<ItemIndexService.IndexedItem>> stored) {
        Long parentId = items.parentId(item).orElse(null);
        if (parentId == null) return Optional.empty();
        return find(parentId, stored)
                .filter(parent -> parent.kind().equals(kind)
                        && Objects.equals(parent.connectionId(), item.connectionId())
                        && Objects.equals(parent.sourceTool(), item.sourceTool()));
    }

    public Map<Long, ItemLabel> labels(long workspaceId, Collection<Long> ids) {
        if (ids.isEmpty()) return Map.of();
        Map<Long, ItemLabel> labels = new HashMap<>();
        for (var row : rows.findConnected(workspaceId, List.copyOf(ids))) {
            var tool = IntegrationKind.fromName(row.provider().type().name());
            var kind = new ItemKind(row.item().getKind());
            var manifest = ScmManifest.find(manifests, tool);
            if (manifest.isEmpty()) continue;
            var work = row.work();
            String path = row.repository().path();
            boolean gone = row.item().getRemoved() || (work != null && work.deleted());
            String title = path;
            if (work != null)
                title = work.title() != null ? work.title() : manifest.get().nativeNumber(kind, work.number());
            labels.put(
                    row.item().getId(),
                    label(
                            row.item().getId(),
                            tool,
                            kind,
                            work == null ? null : work.number(),
                            title,
                            path,
                            gone ? null : work == null ? row.repository().url() : work.url()));
        }
        return Map.copyOf(labels);
    }

    ItemLabel label(
            ItemRef item,
            WorkspaceConnectionRef integration,
            @Nullable Integer number,
            String title,
            @Nullable String container,
            @Nullable String url) {
        requireOrigin(item, integration);
        return label(item.itemId(), integration.kind(), item.kind(), number, title, container, url);
    }

    private ItemLabel label(
            long id,
            IntegrationKind provider,
            ItemKind kind,
            @Nullable Integer number,
            String title,
            @Nullable String container,
            @Nullable String url) {
        var manifest = ScmManifest.find(manifests, provider).orElseThrow(ScmItemAccess::invisible);
        String noun = manifest.nameFor(descriptors.require(kind)).one();
        String prefix = kind.equals(ScmItemEvents.PULL_REQUEST_REVIEW) ? "Review of " : "";
        String label = number == null ? title : prefix + manifest.nativeNumber(kind, number);
        return new ItemLabel(id, label, prefix + title, noun, number, container, url, provider);
    }

    static void requireOrigin(ItemRef item, WorkspaceConnectionRef integration) {
        if (item.workspaceId() != integration.workspaceId()
                || connectionId(item) != integration.connectionId()
                || !integration.kind().name().equals(item.sourceTool())) throw invisible();
    }

    static long connectionId(ItemRef item) {
        Long id = item.connectionId();
        if (id == null) throw invisible();
        return id;
    }

    static ItemCaptureException invisible() {
        return new ItemCaptureException(
                ItemCaptureCode.ITEM_NOT_VISIBLE, "SCM item does not belong to this workspace reference");
    }

    static ItemCaptureException gone() {
        return new ItemCaptureException(ItemCaptureCode.ITEM_REMOVED, "SCM item is unavailable");
    }
}
