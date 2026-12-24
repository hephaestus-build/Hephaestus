package de.tum.cit.aet.hephaestus.work.outline.webhook;

import de.tum.cit.aet.hephaestus.connections.inbox.EventAttempt;
import de.tum.cit.aet.hephaestus.connections.inbox.EventTypeKey;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEvent;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventHandler;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineAccess;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineDeletion;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineDeliveries;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineEventType;
import de.tum.cit.aet.hephaestus.connections.provider.outline.client.model.OutlineDocumentModel;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.outline.sync.OutlineDocumentSyncScheduler;
import de.tum.cit.aet.hephaestus.work.outline.sync.OutlineMirrorRetentionService;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Consumes a verified Outline event off the provider inbox and triggers a targeted refresh of the owning
 * workspace's mirror: {@code documents.*} refreshes one document (falling back to a whole-workspace reconcile when
 * the delivery carries no payload id), {@code collections.*} refreshes the catalog, anything else is acked and
 * ignored.
 *
 * <p>All Outline events collapse onto a single logical key ({@link OutlineEventType#KEY}); routing happens on the
 * body's event name, while the specific event still travels on the subject and dedup key for observability.
 *
 * <p>The workspace is resolved from the subscription id in the (HMAC-covered) body, never from the subject. The
 * receiver verified the delivery against the route it was posted to ({@link ProviderEvent#ROUTE}), and
 * {@link OutlineDeliveries#forDelivery} drops it if that subscription registered another route.
 * Throwing propagates to the consumer's error handler rather than being swallowed.
 */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true", matchIfMissing = false)
public class OutlineWebhookEventHandler implements ProviderEventHandler<JsonNode> {

    private static final Logger log = LoggerFactory.getLogger(OutlineWebhookEventHandler.class);

    private final OutlineAccess access;
    private final OutlineDeliveries deliveries;
    private final OutlineDocumentSyncScheduler syncScheduler;
    private final OutlineMirrorRetentionService retention;
    private final ObjectMapper objectMapper;

    public OutlineWebhookEventHandler(
            OutlineAccess access,
            OutlineDeliveries deliveries,
            OutlineDocumentSyncScheduler syncScheduler,
            OutlineMirrorRetentionService retention,
            ObjectMapper objectMapper) {
        this.access = access;
        this.deliveries = deliveries;
        this.syncScheduler = syncScheduler;
        this.retention = retention;
        this.objectMapper = objectMapper;
    }

    @Override
    public EventTypeKey key() {
        return OutlineEventType.KEY;
    }

    @Override
    public Class<JsonNode> payloadType() {
        return JsonNode.class;
    }

    @Override
    public void handle(JsonNode root, EventAttempt attempt) {
        var deletion = OutlineDeletion.in(root).orElse(null);
        if (deletion != null) {
            deliveries
                    .forDeletion(
                            root.path("webhookSubscriptionId").asString(""),
                            attempt.stored().header(ProviderEvent.ROUTE))
                    .ifPresent(source -> retention.applyDeletion(source, deletion, attempt));
            return;
        }
        Delivery delivery = parse(root);
        var grant = deliveries
                .forDelivery(delivery.subscriptionId(), attempt.stored().header(ProviderEvent.ROUTE))
                .orElse(null);
        if (grant == null) {
            // There is nothing to refresh. Return normally, so the inbox does not try the delivery again.
            return;
        }
        String event = delivery.event();
        OutlineEventType type = OutlineEventType.of(event).orElse(null);
        if (type == OutlineEventType.DOCUMENT) {
            if (delivery.payloadId().isBlank()) {
                // Cannot target without a document id — fall back to the authoritative reconcile.
                syncScheduler.syncWorkspaceNow(grant, attempt);
            } else {
                syncScheduler.refreshDocumentNow(grant, event, delivery.payloadId(), delivery.model(), attempt);
            }
        } else if (type == OutlineEventType.COLLECTION) {
            syncScheduler.refreshCollectionCatalogNow(grant, attempt);
        } else {
            log.debug("outline.consumer: ignoring event '{}' for workspaceId={}", event, grant.workspaceId());
        }
        // A write is refused when the connection or key changes after the lookup above. Do not settle that delivery:
        // the retry uses the current key, or drops the delivery if the connection ended.
        access.requireCurrent(grant);
    }

    private Delivery parse(JsonNode root) {
        String event = root.path("event").asString("");
        return new Delivery(
                root.path("webhookSubscriptionId").asString(""),
                event,
                root.path("payload").path("id").asString(""),
                parseModel(event, root.path("payload").path("model")));
    }

    /**
     * Parses the delivery's {@code payload.model} into document metadata when the event is a document
     * event carrying a usable model (an id and a collection id). The webhook HMAC (verified upstream)
     * covers the whole envelope, so a model that parses is trusted metadata, letting the sync path skip
     * its own {@code documents.info} round-trip. The text of the document still comes from
     * {@code documents.export}, and never from the envelope. Returns {@code null} on any parse
     * failure or an incomplete model, so the sync path falls back to a {@code documents.info} call.
     */
    private @Nullable OutlineDocumentModel parseModel(String event, JsonNode modelNode) {
        if (OutlineEventType.of(event).orElse(null) != OutlineEventType.DOCUMENT
                || modelNode == null
                || modelNode.isMissingNode()
                || modelNode.isNull()) {
            return null;
        }
        if (modelNode.path("id").asString("").isBlank()
                || modelNode.path("collectionId").asString("").isBlank()) {
            return null;
        }
        try {
            return objectMapper.treeToValue(modelNode, OutlineDocumentModel.class);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * The routing-relevant fields of one delivery; blanks/null when absent/unparsable.
     * {@code model} is the pre-parsed {@code payload.model} (document events only, {@code null} when
     * absent/incomplete) — see {@link #parseModel}.
     */
    private record Delivery(
            String subscriptionId,
            String event,
            String payloadId,
            @Nullable OutlineDocumentModel model) {}
}
