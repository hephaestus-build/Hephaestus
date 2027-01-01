package de.tum.cit.aet.hephaestus.work.integrations.outline.item;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline.Access;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocumentSnapshot;
import de.tum.cit.aet.hephaestus.work.spi.FoundBy;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventInput;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventName;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true")
@RequiredArgsConstructor
public class OutlineDocumentEventRecorder {
    private final ItemIndexService items;
    private final OutlineDocumentRepository documents;

    private final ConnectionLocks locks;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Optional<UUID> record(
            Access grant,
            @Nullable OutlineDocumentSnapshot document,
            @Nullable String outlineEventName,
            Instant occurredAt,
            FoundBy foundBy,
            EventSteps attempt) {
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
        if (event == null || !locks.share(grant.workspaceId(), ConnectionFencingToken.from(grant.grant())))
            return Optional.empty();
        long workspaceId = grant.workspaceId();
        if (!attempt.claim("outline.document.event." + document.id())) return Optional.empty();
        var item = documents.selected(workspaceId, grant.connectionId(), document.id());
        if (item.isEmpty()) return Optional.empty();
        var version = document.itemVersion(hash);
        Instant nativeTime = switch (outlineEventName == null ? "" : outlineEventName) {
            case "documents.publish" -> document.publishedAt();
            case "documents.update" -> document.outlineUpdatedAt();
            default -> document.archivedAt();
        };
        return Optional.of(items.record(new ItemEventInput(
                workspaceId,
                item.get(),
                event,
                version.value(),
                nativeTime == null ? occurredAt : nativeTime,
                foundBy,
                null,
                null)));
    }
}
