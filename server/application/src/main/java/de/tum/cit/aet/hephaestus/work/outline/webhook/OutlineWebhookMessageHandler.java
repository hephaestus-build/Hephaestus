package de.tum.cit.aet.hephaestus.work.outline.webhook;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService.OutlineSubscription;
import de.tum.cit.aet.hephaestus.connections.handler.IntegrationMessageHandler;
import de.tum.cit.aet.hephaestus.connections.handler.PayloadParsingException;
import de.tum.cit.aet.hephaestus.connections.handler.ProviderEvent;
import de.tum.cit.aet.hephaestus.connections.outline.client.OutlineAccess;
import de.tum.cit.aet.hephaestus.connections.outline.client.model.OutlineDocumentModel;
import de.tum.cit.aet.hephaestus.connections.spi.EventTypeKey;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationRef;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.OutlineOriginPolicy;
import de.tum.cit.aet.hephaestus.work.outline.sync.OutlineDocumentSyncScheduler;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Consumes a verified Outline event off the provider inbox and triggers a targeted refresh of the owning
 * workspace's mirror: {@code documents.*} refreshes one document (falling back to a whole-workspace reconcile when
 * the delivery carries no payload id), {@code collections.*} refreshes the catalog, anything else is acked and
 * ignored.
 *
 * <p>All Outline events collapse onto a single logical key ({@link #EVENT_TYPE}); routing happens on the body's
 * event name, while the specific event still travels on the subject and dedup key for observability.
 *
 * <p>The workspace is resolved from the subscription id in the (HMAC-covered) body, never from the subject. The
 * receiver verified the delivery against the route it was posted to ({@link ProviderEvent#OUTLINE_ROUTE});
 * a delivery whose route is not the one that subscription registered was signed for another connection and is
 * dropped.
 * Throwing propagates to the consumer's poison handler rather than being swallowed.
 */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true", matchIfMissing = false)
public class OutlineWebhookMessageHandler implements IntegrationMessageHandler {

    /** The single logical event key every Outline event resolves to. */
    public static final String EVENT_TYPE = "document";

    private static final Logger log = LoggerFactory.getLogger(OutlineWebhookMessageHandler.class);

    private final ConnectionService connectionService;
    private final OutlineAccess access;
    private final OutlineDocumentSyncScheduler syncScheduler;
    private final ObjectMapper objectMapper;
    private final OutlineOriginPolicy originPolicy;

    public OutlineWebhookMessageHandler(
            ConnectionService connectionService,
            OutlineAccess access,
            OutlineDocumentSyncScheduler syncScheduler,
            ObjectMapper objectMapper,
            OutlineOriginPolicy originPolicy) {
        this.connectionService = connectionService;
        this.access = access;
        this.syncScheduler = syncScheduler;
        this.objectMapper = objectMapper;
        this.originPolicy = originPolicy;
    }

    @Override
    public EventTypeKey key() {
        return new EventTypeKey(IntegrationKind.OUTLINE, EVENT_TYPE);
    }

    @Override
    public void onMessage(ProviderEvent stored) {
        Delivery delivery = parse(stored.payload());
        Optional<OutlineSubscription> subscription =
                connectionService.findOutlineSubscription(delivery.subscriptionId());
        String serverUrl = subscription.map(OutlineSubscription::serverUrl).orElse(null);
        if (serverUrl == null || !originPolicy.allows(serverUrl)) {
            // The subscription was deleted/disconnected between publish and consume. Nothing to
            // refresh; ACK-as-no-op (returning normally) rather than NAK-looping forever.
            log.debug("outline.consumer: no ACTIVE subscription for delivery, skipping");
            return;
        }
        if (!subscription.get().route().equals(stored.header(ProviderEvent.OUTLINE_ROUTE))) {
            log.warn("outline.consumer: delivery route does not match its subscription, dropping");
            return;
        }
        long workspaceId = subscription.get().workspaceId();
        // The subscription names a workspace, not a connection. Another connection's server must not receive its work.
        var grant = access.find(new IntegrationRef(IntegrationKind.OUTLINE, workspaceId, null))
                .map(OutlineAccess.Install::grant)
                .filter(current -> current.serverUrl().equals(serverUrl))
                .orElse(null);
        if (grant == null) {
            log.warn("outline.consumer: workspaceId={} has no single usable connection, dropping", workspaceId);
            return;
        }
        String event = delivery.event();
        if (event.startsWith(OutlineWebhookEvents.DOCUMENT_PREFIX)) {
            if (delivery.payloadId().isBlank()) {
                // Cannot target without a document id — fall back to the authoritative reconcile.
                syncScheduler.syncWorkspaceNow(grant);
            } else {
                syncScheduler.refreshDocumentNow(grant, event, delivery.payloadId(), delivery.model());
            }
        } else if (event.startsWith(OutlineWebhookEvents.COLLECTION_PREFIX)) {
            syncScheduler.refreshCollectionCatalogNow(
                    grant, event, delivery.payloadId().isBlank() ? null : delivery.payloadId());
        } else {
            log.debug("outline.consumer: ignoring event '{}' for workspaceId={}", event, workspaceId);
        }
        // A write is refused when the connection or key changes after the lookup above. Do not settle that delivery:
        // the retry uses the current connection, or drops the delivery if there is none.
        grant.requireCurrent(access);
    }

    private Delivery parse(byte[] body) {
        if (body == null || body.length == 0) {
            throw new PayloadParsingException("Outline webhook payload is empty");
        }
        try {
            JsonNode root = objectMapper.readTree(body);
            String event = root.path("event").asString("");
            return new Delivery(
                    root.path("webhookSubscriptionId").asString(""),
                    event,
                    root.path("payload").path("id").asString(""),
                    parseModel(event, root.path("payload").path("model")));
        } catch (JacksonException e) {
            throw new PayloadParsingException("Outline webhook payload cannot be parsed", e);
        }
    }

    /**
     * Parses the delivery's {@code payload.model} into document metadata when the event is a document
     * event carrying a usable model (an id and a collection id). The webhook HMAC (verified upstream)
     * covers the whole envelope, so a model that parses is trusted metadata, letting the sync path skip
     * its own {@code documents.info} round-trip — the document BODY never travels in the envelope, so
     * {@code documents.export} still runs whenever content is needed. Returns {@code null} on any parse
     * failure or an incomplete model, so the sync path falls back to a {@code documents.info} call.
     */
    private @Nullable OutlineDocumentModel parseModel(String event, JsonNode modelNode) {
        if (!event.startsWith(OutlineWebhookEvents.DOCUMENT_PREFIX)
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
