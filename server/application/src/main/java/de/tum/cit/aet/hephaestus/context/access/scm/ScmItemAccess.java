package de.tum.cit.aet.hephaestus.context.access.scm;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemQueryRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemRows;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmManifest;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredRevision;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemLabel;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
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

    /** Disconnecting keeps the workspace identity but leaves no copy that can answer. A different copy cannot substitute. */
    public List<Long> connectedIds(long workspaceId, Collection<ItemRef> refs) {
        if (refs.isEmpty()) return List.of();
        var ids = refs.stream().map(ItemRef::itemId).distinct().toList();
        var actual = items.findAllIndexed(workspaceId, ids);
        for (var ref : refs) {
            var item = actual.get(ref.itemId());
            if (item == null
                    || ref.workspaceId() != workspaceId
                    || !ref.kind().equals(item.ref().kind())
                    || ((item.removed() || item.ref().connectionId() != null)
                            && !item.ref().equals(ref)))
                throw new ItemCaptureException(
                        ItemCaptureCode.ITEM_NOT_VISIBLE, "Item reference does not match its workspace identity");
        }
        return actual.values().stream()
                .map(ItemIndexService.IndexedItem::ref)
                .filter(ref -> ref.connectionId() != null)
                .map(ItemRef::itemId)
                .toList();
    }

    /**
     * The version fields of an issue or a pull request of {@code kind}, without loading the work; empty for another kind
     * or a row of another type.
     */
    public Optional<StoredRevision> work(ItemKind kind, long sourceId) {
        if (!kind.isChange() && !kind.isIssue()) return Optional.empty();
        return stored.revision(sourceId).filter(work -> work.change() == kind.isChange());
    }

    /**
     * The item as the index has it. An item of another workspace, a removed one, and one whose connection has ended are
     * not visible, and no stored work is read for them. {@link ScmRepositoryAccess} decides about the repository.
     */
    public ItemRef require(ItemRef item) {
        var indexed = items.find(item.workspaceId(), item.itemId())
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
        return items.find(workspaceId, itemId).filter(item -> !item.removed()).map(ItemIndexService.IndexedItem::ref);
    }

    /** The item of one stored work that came through this connection; empty when it is removed. */
    public Optional<ItemRef> findOnConnection(long workspaceId, long connectionId, ItemKind kind, long sourceId) {
        return selections
                .work(workspaceId, connectionId, List.of(kind.value()), sourceId)
                .map(ScmItemQueryRepository.Selection::item);
    }

    /**
     * The item's parent of {@code kind}. A parent that is missing, gone or of another kind makes the item not visible:
     * no read can be authorized through it. An item without a parent is not visible either, never a crash. A removed
     * parent says nothing about the item itself: a repository that the workspace stopped monitoring keeps its pull
     * requests, so only the item's own removal is {@link ItemCaptureCode#ITEM_REMOVED}.
     */
    public ItemRef parent(ItemRef item, ItemKind kind) {
        try {
            return findParent(item, kind)
                    .orElseThrow(() ->
                            new ItemCaptureException(ItemCaptureCode.ITEM_NOT_VISIBLE, "Parent item is unavailable"));
        } catch (ItemCaptureException removed) {
            if (removed.code() != ItemCaptureCode.ITEM_REMOVED) throw removed;
            throw new ItemCaptureException(ItemCaptureCode.ITEM_NOT_VISIBLE, "Parent item has been removed", removed);
        }
    }

    public Optional<ItemRef> findParent(ItemRef item, ItemKind kind) {
        Long parentId = items.parentId(item).orElse(null);
        if (parentId == null) return Optional.empty();
        return find(item.workspaceId(), parentId)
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

    public ItemLabel label(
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

    public static long connectionId(ItemRef item) {
        Long id = item.connectionId();
        if (id == null) throw invisible();
        return id;
    }

    public static ItemCaptureException invisible() {
        return new ItemCaptureException(
                ItemCaptureCode.ITEM_NOT_VISIBLE, "SCM item does not belong to this workspace reference");
    }

    public static ItemCaptureException gone() {
        return new ItemCaptureException(ItemCaptureCode.ITEM_REMOVED, "SCM item is unavailable");
    }
}
