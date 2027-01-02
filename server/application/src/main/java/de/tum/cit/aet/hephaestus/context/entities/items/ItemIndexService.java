package de.tum.cit.aet.hephaestus.context.entities.items;

import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.item.Item;
import de.tum.cit.aet.hephaestus.context.entities.items.item.ItemRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.item.ItemRepository.Selection;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.StoredWorkReads;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventDefinition.Signal;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventInput;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ProviderOccasion;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RetainedOccasions;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkPins;
import de.tum.cit.aet.hephaestus.context.queries.ItemEventService;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Workspace identities. Only the provider can prove which import a reader may open. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ItemIndexService {
    private final ItemRepository repository;
    private final ItemEventService events;
    private final ObjectProvider<StoredWorkReads> sources;

    @Transactional
    public void submit(long workspaceId, ItemKind kind, long submissionId) {
        if (workspaceId <= 0 || !kind.isCapturedWork() || submissionId <= 0)
            throw new IllegalArgumentException("Invalid submission");
        repository.submit(workspaceId, kind.value(), submissionId);
    }

    public Optional<ItemRef> findSubmission(long workspaceId, String kind, long submissionId) {
        return repository
                .findByWorkspaceIdAndKindAndSubmissionId(workspaceId, new ItemKind(kind), submissionId)
                .map(ItemIndexService::ref);
    }

    /** Also finds a withdrawn item for erasure. This lookup never grants access to content. */
    public Optional<Long> findNative(long workspaceId, long serverId, ItemKind kind, String nativeId) {
        return repository.nativeItem(
                workspaceId, serverId, Objects.requireNonNull(kind.sourceTool()), kind.value(), nativeId);
    }

    public Optional<Long> submissionId(long workspaceId, long itemId) {
        return repository.findByIdAndWorkspaceId(itemId, workspaceId).map(Item::getSubmissionId);
    }

    public Optional<Long> parentId(ItemRef item) {
        return item.connectionId() == null
                ? Optional.empty()
                : repository.parent(item.workspaceId(), item.connectionId(), item.itemId());
    }

    public Map<Long, Long> submissionIds(long workspaceId, Collection<Long> ids) {
        return repository.selected(workspaceId, ids.toArray(Long[]::new)).stream()
                .filter(row -> row.submission() != null)
                .collect(Collectors.toUnmodifiableMap(Selection::id, row -> Objects.requireNonNull(row.submission())));
    }

    /** Work that loses its last copy when this connection is removed. */
    public List<Long> imports(WorkspaceConnectionRef source) {
        return repository.importedIds(
                source.workspaceId(), source.connectionId(), source.kind().name());
    }

    public Map<Long, ItemRef> findAll(long workspaceId, Collection<Long> itemIds) {
        return repository.selected(workspaceId, itemIds.toArray(Long[]::new)).stream()
                .collect(Collectors.toUnmodifiableMap(Selection::id, row -> ref(workspaceId, row)));
    }

    public Map<Long, IndexedItem> findAllIndexed(long workspaceId, Collection<Long> itemIds) {
        return repository.selected(workspaceId, itemIds.toArray(Long[]::new)).stream()
                .collect(Collectors.toUnmodifiableMap(
                        Selection::id, row -> new IndexedItem(ref(workspaceId, row), row.removed())));
    }

    private static ItemRef ref(long workspace, Selection row) {
        return new ItemRef(workspace, row.id(), new ItemKind(row.kind()), row.connection());
    }

    public Optional<IndexedItem> find(long workspaceId, long itemId) {
        return repository.findByIdAndWorkspaceId(itemId, workspaceId).map(ItemIndexService::indexed);
    }

    public record IndexedItem(ItemRef ref, boolean removed) {}

    private static IndexedItem indexed(Item item) {
        return new IndexedItem(ref(item), item.getRemovedAt() != null);
    }

    public List<Long> childIds(long workspaceId, long parentId) {
        return repository.childIds(workspaceId, parentId);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public ItemRef lock(long workspaceId, long itemId) {
        return lockItem(workspaceId, itemId);
    }

    private ItemRef lockItem(long workspaceId, long itemId) {
        return repository
                .lockByIdAndWorkspaceId(itemId, workspaceId)
                .map(ItemIndexService::ref)
                .orElseThrow(() -> new IllegalArgumentException("Item does not belong to the workspace"));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<ItemKind> lockIfPresent(long workspaceId, long itemId) {
        return repository.lockByIdAndWorkspaceId(itemId, workspaceId).map(Item::getKind);
    }

    /** The observation identifies a native revision. Only the selected source can pin the corresponding work. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordObservation(ItemDescriptor descriptor, ProviderOccasion event) {
        var item = event.item();
        if (!descriptor.kind().equals(item.kind()) || !item.equals(lockItem(item.workspaceId(), item.itemId())))
            throw new SecurityException("The selected connection changed");
        // An issue or change opens once. A late webhook can see a newer version than the initial sync did.
        var opening = (item.kind().isIssue() || item.kind().isChange())
                        && descriptor.events().stream()
                                .anyMatch(entry -> entry.name().equals(event.name()) && entry.signal() == Signal.OPENED)
                ? events.opening(item, event.name())
                : Optional.<Boolean>empty();
        if (opening.orElse(false)) return;
        var reader = sources.getObject().require(item);
        ItemVersion version;
        try {
            version = reader.currentVersion(item)
                    .orElseGet(() -> reader.pin(item, null).version());
        } catch (ItemCaptureException unavailable) {
            if (unavailable.code() != ItemCaptureCode.VERSION_UNAVAILABLE
                    && unavailable.code() != ItemCaptureCode.SOURCE_NOT_READY) throw unavailable;
            var fence = fence(reader, item);
            if (unavailable.code() == ItemCaptureCode.SOURCE_NOT_READY || fence.isEmpty())
                events.unavailable(unavailable.code());
            if (fence.isEmpty()) {
                if (opening.isPresent()) return;
                events.recordWithheld(
                        item,
                        event.name(),
                        event.occurredAt(),
                        event.foundBy(),
                        event.actorUserId(),
                        event.sourceKey(),
                        event.changes());
                return;
            }
            events.record(new ItemEventInput(
                            item.workspaceId(),
                            item.itemId(),
                            event.name(),
                            null,
                            fence.orElseThrow(),
                            event.occurredAt(),
                            event.foundBy(),
                            event.actorUserId(),
                            null,
                            reader instanceof RetainedOccasions retained
                                    ? retained.retain(item, null, event.foundBy())
                                    : null,
                            event.sourceKey(),
                            event.providerTime())
                    .changing(null, event.changes()));
            return;
        }
        if (event.nativeRevision() != null
                && !descriptor.providerVersion(version).equals(event.nativeRevision())) return;
        events.record(new ItemEventInput(
                        item.workspaceId(),
                        item.itemId(),
                        event.name(),
                        version.value(),
                        null,
                        event.occurredAt(),
                        event.foundBy(),
                        event.actorUserId(),
                        null,
                        reader instanceof RetainedOccasions retained
                                ? retained.retain(item, version, event.foundBy())
                                : null,
                        event.sourceKey(),
                        event.providerTime())
                .changing(null, event.changes()));
    }

    private static Optional<String> fence(WorkPins reader, ItemRef item) {
        try {
            return reader instanceof RetainedOccasions retained ? retained.pendingFence(item) : Optional.empty();
        } catch (ItemCaptureException unavailable) {
            if (unavailable.code() == ItemCaptureCode.VERSION_UNAVAILABLE
                    || unavailable.code() == ItemCaptureCode.SOURCE_NOT_READY
                    || unavailable.code() == ItemCaptureCode.ITEM_NOT_VISIBLE) return Optional.empty();
            throw unavailable;
        }
    }

    @Transactional
    public UUID record(ItemEventInput event) {
        return events.record(event);
    }

    private static ItemRef ref(Item item) {
        return new ItemRef(item.getWorkspaceId(), item.getId(), item.getKind(), item.getActingConnectionId());
    }
}
