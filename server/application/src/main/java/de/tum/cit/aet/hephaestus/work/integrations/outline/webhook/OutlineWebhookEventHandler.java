package de.tum.cit.aet.hephaestus.work.integrations.outline.webhook;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.contract.Event;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline.Access;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline.Resource;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineWebhookEvents;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.events.WorkEventHandling;
import de.tum.cit.aet.hephaestus.work.integrations.outline.sync.OutlineDocumentNotice;
import de.tum.cit.aet.hephaestus.work.integrations.outline.sync.OutlineDocumentSyncService;
import de.tum.cit.aet.hephaestus.work.integrations.outline.sync.OutlineMirrorRetentionService;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Objects;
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
public class OutlineWebhookEventHandler extends WorkEventHandling<JsonNode> {

    private static final Logger log = LoggerFactory.getLogger(OutlineWebhookEventHandler.class);

    private final Outline access;
    private final OutlineDocumentSyncService syncService;
    private final OutlineMirrorRetentionService retention;

    @Override
    public String tool() {
        return "outline";
    }

    @Override
    public String eventName() {
        return "document";
    }

    @Override
    protected Class<JsonNode> payloadType() {
        return JsonNode.class;
    }

    @Override
    protected void handlePayload(Event delivery, JsonNode root, EventSteps attempt) {
        switch (access.delivery(Objects.requireNonNull(delivery.connection()))) {
            case Outline.Removal removal -> retention.applyDeletion(removal, attempt);
            case Access grant -> {
                refresh(grant, root, attempt);
                if (!access.accepts(grant, Outline.Check.CURRENT))
                    throw new ConnectionEndedException(grant.workspaceId());
            }
        }
    }

    private void refresh(Access grant, JsonNode root, EventSteps attempt) {
        Delivery delivery = parse(root);
        String event = delivery.event();
        Resource type = Resource.of(event).orElse(null);
        if (event.startsWith("comments.")) {
            var id = root.path("payload").path("model").path("documentId").asString("");
            if (!id.isBlank()) syncService.refreshComments(grant, id, attempt);
        } else if (OutlineWebhookEvents.changesAccess(event)) {
            syncService.refreshAccess(grant, attempt);
        } else if (type == Resource.DOCUMENT) {
            if (delivery.payloadId().isBlank()) {
                // Cannot target without a document id — fall back to the authoritative reconcile.
                syncService.syncWorkspace(grant, attempt);
            } else {
                syncService.refreshDocument(grant, event, delivery.payloadId(), delivery.notice(), attempt);
            }
        } else if (type == Resource.COLLECTION) {
            syncService.refreshCollectionCatalog(grant, attempt);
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
