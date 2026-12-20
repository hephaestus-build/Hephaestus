package de.tum.cit.aet.hephaestus.work.outline.item;

import de.tum.cit.aet.hephaestus.connections.consumer.DeliveryInbox;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocumentSnapshot;
import de.tum.cit.aet.hephaestus.work.spi.FoundBy;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventInput;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
public class OutlineDocumentEventRecorder {
    private final ItemIndexService items;

    public OutlineDocumentEventRecorder(ItemIndexService items) {
        this.items = items;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Optional<UUID> record(
            long workspaceId,
            @Nullable OutlineDocumentSnapshot document,
            @Nullable String outlineEventName,
            Instant occurredAt,
            FoundBy foundBy) {
        if (foundBy != FoundBy.WEBHOOK && foundBy != FoundBy.SYNC)
            throw new IllegalArgumentException("Provider events require webhook or sync discovery");
        if (document == null || document.isDeleted()) return Optional.empty();
        String hash = document.contentHash();
        if (hash == null || hash.isBlank()) return Optional.empty();
        ItemEventName event = switch (outlineEventName == null ? "" : outlineEventName) {
            case "documents.publish" -> DocumentEvents.PUBLISHED;
            case "documents.update" -> DocumentEvents.UPDATED;
            case "documents.archive" -> DocumentEvents.ARCHIVED;
            default -> null;
        };
        if (event == null) return Optional.empty();
        if (!DeliveryInbox.claim("outline.document.event." + document.id())) return Optional.empty();
        var item = items.upsert(new ItemRegistration(workspaceId, DocumentEvents.DOCUMENT, document.id(), null, null));
        var version = DocumentEvents.version(
                document.title(), hash, document.archivedAt() != null, document.createdBySubject());
        return Optional.of(items.record(new ItemEventInput(
                workspaceId, item.itemId(), event, version.value(), occurredAt, foundBy, null, null)));
    }
}
