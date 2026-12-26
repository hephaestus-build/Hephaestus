package de.tum.cit.aet.hephaestus.work.outline.webhook;

import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.DocumentGrant;
import de.tum.cit.aet.hephaestus.connections.inbox.EventAttempt;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineChanges;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineDeletion;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineEventType;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.outline.sync.OutlineDocumentNotice;
import de.tum.cit.aet.hephaestus.work.outline.sync.OutlineDocumentSyncScheduler;
import de.tum.cit.aet.hephaestus.work.outline.sync.OutlineMirrorRetentionService;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** Refreshes the part of the mirror that an admitted Outline event names. */
@RequiredArgsConstructor
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true", matchIfMissing = false)
public class OutlineMirrorChanges implements OutlineChanges {

    private static final Logger log = LoggerFactory.getLogger(OutlineMirrorChanges.class);

    private final OutlineDocumentSyncScheduler syncScheduler;
    private final OutlineMirrorRetentionService retention;

    @Override
    public void delete(WorkspaceConnectionRef source, OutlineDeletion deletion, EventAttempt attempt) {
        retention.applyDeletion(source, deletion, attempt);
    }

    @Override
    public void refresh(DocumentGrant grant, JsonNode root, EventAttempt attempt) {
        Delivery delivery = parse(root);
        String event = delivery.event();
        OutlineEventType type = OutlineEventType.of(event).orElse(null);
        if (type == OutlineEventType.DOCUMENT) {
            if (delivery.payloadId().isBlank()) {
                // Cannot target without a document id — fall back to the authoritative reconcile.
                syncScheduler.syncWorkspaceNow(grant, attempt);
            } else {
                syncScheduler.refreshDocumentNow(grant, event, delivery.payloadId(), delivery.notice(), attempt);
            }
        } else if (type == OutlineEventType.COLLECTION) {
            syncScheduler.refreshCollectionCatalogNow(grant, attempt);
        } else {
            log.debug("outline.consumer: ignoring event '{}' for workspaceId={}", event, grant.workspaceId());
        }
    }

    private static Delivery parse(JsonNode root) {
        JsonNode payload = root.path("payload");
        JsonNode document = payload.path("model");
        return new Delivery(
                root.path("event").asString(""),
                payload.path("id").asString(""),
                new OutlineDocumentNotice(
                        document.path("collectionId").asString(null),
                        time(document.path("updatedAt")),
                        time(document.path("archivedAt"))));
    }

    /** A time that cannot be read is no time: the sync then asks Outline for the current state. */
    private static @Nullable Instant time(JsonNode value) {
        try {
            return value.isString() ? Instant.parse(value.asString()) : null;
        } catch (DateTimeParseException unreadable) {
            return null;
        }
    }

    /** The fields of one delivery. An absent text is empty. */
    private record Delivery(String event, String payloadId, OutlineDocumentNotice notice) {}
}
