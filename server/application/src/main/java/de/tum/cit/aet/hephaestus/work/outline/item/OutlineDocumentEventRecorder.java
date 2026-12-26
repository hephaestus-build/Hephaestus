package de.tum.cit.aet.hephaestus.work.outline.item;

import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.DocumentGrant;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.connections.inbox.EventAttempt;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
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
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true")
public class OutlineDocumentEventRecorder {
    private final ItemIndexService items;

    private final ConnectionLocks locks;

    public OutlineDocumentEventRecorder(ItemIndexService items, ConnectionLocks locks) {
        this.locks = locks;
        this.items = items;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Optional<UUID> record(
            DocumentGrant grant,
            @Nullable OutlineDocumentSnapshot document,
            @Nullable String outlineEventName,
            Instant occurredAt,
            FoundBy foundBy,
            EventAttempt attempt) {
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
        if (event == null || !locks.share(grant.workspaceId(), grant.connection())) return Optional.empty();
        long workspaceId = grant.workspaceId();
        if (!attempt.claim("outline.document.event." + document.id())) return Optional.empty();
        var item = items.upsert(new ItemRegistration(workspaceId, DocumentEvents.DOCUMENT, document.id(), null, null));
        var version = DocumentEvents.version(
                document.title(), hash, document.archivedAt() != null, document.createdBySubject());
        return Optional.of(items.record(new ItemEventInput(
                workspaceId, item.itemId(), event, version.value(), occurredAt, foundBy, null, null)));
    }
}
