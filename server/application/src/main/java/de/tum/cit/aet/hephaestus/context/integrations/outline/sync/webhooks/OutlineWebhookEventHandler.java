package de.tum.cit.aet.hephaestus.context.integrations.outline.sync.webhooks;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionClients;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventHandler;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventRouter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline.Access;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline.Resource;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineWebhookEvents;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineWebhookEvents.Payload;
import de.tum.cit.aet.hephaestus.context.integrations.outline.sync.jobs.OutlineDocumentNotice;
import de.tum.cit.aet.hephaestus.context.integrations.outline.sync.jobs.OutlineDocumentSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.outline.sync.jobs.OutlineMirrorRetentionService;
import de.tum.cit.aet.hephaestus.context.sync.inbox.IntegrationEvents;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Refreshes the part of the mirror that an admitted Outline event names. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true", matchIfMissing = false)
public class OutlineWebhookEventHandler implements EventHandler {

    private static final Logger log = LoggerFactory.getLogger(OutlineWebhookEventHandler.class);

    private final IntegrationEvents<Payload> events;
    private final Outline access;
    private final OutlineDocumentSyncService syncService;
    private final OutlineMirrorRetentionService retention;

    private final OutlineObservations observations;

    OutlineWebhookEventHandler(
            Integration<?, ?, Payload, ?> integration,
            ObjectMapper mapper,
            TransactionTemplate transactions,
            EventRouter.Routing routing,
            ConnectionClients clients,
            Outline access,
            OutlineDocumentSyncService syncService,
            OutlineMirrorRetentionService retention,
            OutlineObservations observations) {
        this.events = new IntegrationEvents<>(
                integration,
                event -> new OutlineWebhookEvents.Notice(mapper.readTree(event.content())),
                transactions,
                routing,
                clients::open);
        this.access = access;
        this.syncService = syncService;
        this.retention = retention;
        this.observations = observations;
    }

    @Override
    public String tool() {
        return IntegrationKind.OUTLINE.path();
    }

    @Override
    public Answer handle(Event event, EventSteps steps) {
        return events.handle(this, event, steps, this::refresh);
    }

    @Override
    public String eventName() {
        return "document";
    }

    private Optional<Payload> refresh(Receiver receiver, Event delivery, Payload payload, EventSteps attempt) {
        var proof = access.delivery(Objects.requireNonNull(delivery.connection()));
        if (proof.source().workspaceId() != receiver.workspaceId()
                || proof.source().connectionId() != receiver.connectionId())
            throw new SecurityException("The Outline subscription belongs to a different connection");
        return switch (proof) {
            case Outline.Removal removal -> {
                retention.applyDeletion(removal, attempt);
                yield Optional.empty();
            }
            case Access grant -> {
                refresh(grant, payload.event(), attempt);
                if (!access.accepts(grant, Outline.Check.CURRENT))
                    throw new ConnectionEndedException(grant.workspaceId());
                yield observations.refreshed(grant, payload.event());
            }
        };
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
