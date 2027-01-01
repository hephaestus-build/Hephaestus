package de.tum.cit.aet.hephaestus.work.api;

import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.work.item.Item;
import de.tum.cit.aet.hephaestus.work.item.ItemRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemService;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmVersion;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventInput;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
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
    private final ObjectProvider<ScmItemService> changes;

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
        return repository.findByWorkspaceIdAndIdIn(workspaceId, List.copyOf(ids)).stream()
                .filter(row -> row.getKind().isCapturedWork())
                .collect(Collectors.toUnmodifiableMap(
                        Item::getId, row -> Objects.requireNonNull(row.getSubmissionId())));
    }

    /** Work that loses its last copy when this connection is removed. */
    public List<Long> imports(WorkspaceConnectionRef source) {
        return repository.importedIds(
                source.workspaceId(), source.connectionId(), source.kind().name());
    }

    public Map<Long, ItemRef> findAll(long workspaceId, Collection<Long> itemIds) {
        return repository.findByWorkspaceIdAndIdIn(workspaceId, List.copyOf(itemIds)).stream()
                .collect(Collectors.toUnmodifiableMap(Item::getId, ItemIndexService::ref));
    }

    public Map<Long, IndexedItem> findAllIndexed(long workspaceId, Collection<Long> itemIds) {
        return repository.findByWorkspaceIdAndIdIn(workspaceId, List.copyOf(itemIds)).stream()
                .collect(Collectors.toUnmodifiableMap(Item::getId, ItemIndexService::indexed));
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
        return repository
                .lockByIdAndWorkspaceId(itemId, workspaceId)
                .map(ItemIndexService::ref)
                .orElseThrow(() -> new IllegalArgumentException("Item does not belong to the workspace"));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<ItemKind> lockIfPresent(long workspaceId, long itemId) {
        return repository.lockByIdAndWorkspaceId(itemId, workspaceId).map(Item::getKind);
    }

    /** A provider delivers the head. The event ledger identifies the whole change, including the base and description. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordObservation(Receiver source, ItemEventInput event) {
        var item = lock(source.workspaceId(), event.itemId());
        if (event.workspaceId() != source.workspaceId() || !Objects.equals(item.connectionId(), source.connectionId()))
            throw new SecurityException("The selected connection changed");
        if (!item.kind().isChange()) {
            events.record(event);
            return;
        }
        var reader = changes.getObject();
        try {
            var version = reader.currentVersion(item)
                    .filter(current -> ScmVersion.reviewedHead(current).equals(event.itemVersion()));
            if (version.isEmpty()) return;
            var pinned = version.orElseThrow();
            events.record(new ItemEventInput(
                    event.workspaceId(),
                    event.itemId(),
                    event.name(),
                    pinned.value(),
                    null,
                    event.occurredAt(),
                    event.foundBy(),
                    event.actorUserId(),
                    event.requestedById(),
                    reader.retain(item, pinned, event.foundBy()),
                    event.sourceKey(),
                    event.providerTime()));
        } catch (ItemCaptureException unavailable) {
            // The mirror writer has kept the unresolved occasion and its fence. A bare head cannot replace it.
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
