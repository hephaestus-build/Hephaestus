package de.tum.cit.aet.hephaestus.context.integrations.outline.sync.webhooks.ingress;

import de.tum.cit.aet.hephaestus.context.connections.integrations.VerifiedEvent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.VerifiedEvent.Subscription;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline.Resource;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineWebhookEvents;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Builds event subjects + dedup keys for Outline webhook deliveries.
 *
 * <p>Subject format: {@code outline.<subscriptionId>.<event>}. The subscription id is a UUID (no
 * dots) and scopes the delivery to a single workspace's registered subscription; the event
 * ({@code documents.update}, …) has its dots replaced by {@code ~} so it never collides with the
 * subject token boundary ({@code documents~update}). Neither token is case-folded: the subscription id
 * is passed through byte-for-byte, because the consumer finds the connection by the ID that Outline gave it.
 *
 * <p>Dedup key: {@code "outline-" + <delivery id>} — the top-level {@code id} of the delivery
 * envelope, a UUID unique per event that Outline reuses across retries of the same delivery.
 * (Never key on {@code payload.id}: two consecutive edits of one document are distinct events
 * with the same document id, and a document-keyed hash would silently swallow the second one
 * inside the provider replay window.) Fallback when the body is unparsable or carries no id:
 * SHA-256 of the raw body (distinct events differ at least in {@code createdAt}). The
 * {@code "outline-"} vendor prefix guarantees cross-vendor uniqueness on the shared window.
 *
 * <p>Subjects are derived on ingest. The consumer side parses them back with
 * {@link OutlineSubjectParser}, which stays ungated because the server role needs it.
 */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true", matchIfMissing = false)
public class OutlineSubjectKeyDeriver {

    static final String SUBJECT_PREFIX = "outline.";
    static final String UNKNOWN_TOKEN = "unknown";

    private final ObjectMapper objectMapper;

    public OutlineSubjectKeyDeriver(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /** @param route the route that verified the delivery, as {@link OutlineWebhookSigningSecret.Issued#route()} writes it */
    public VerifiedEvent read(JsonNode payload, String route) {
        String subscription = textOrEmpty(payload, "webhookSubscriptionId");
        return new VerifiedEvent(
                deriveSubject(payload),
                subscription.isEmpty() ? null : new Subscription(subscription, route),
                OutlineDeletion.in(payload).isPresent(),
                resources(payload));
    }

    /**
     * What the inbox stores of a delivery: which event, on which document or collection, and when. Outline also sends the
     * complete document, with its text and the people who wrote it, and it sends this also for collections that nobody
     * selected. So the rest stays out of the inbox. A body that is no JSON stays as it is, and the
     * pipeline refuses it.
     */
    public byte[] contentToStore(byte[] body) {
        JsonNode delivery = tryParse(body);
        if (delivery == null) return body;
        ObjectNode kept = objectMapper.createObjectNode();
        copyTexts(delivery, kept, "id", "webhookSubscriptionId", "event", "createdAt");
        JsonNode about = delivery.path("payload");
        ObjectNode keptAbout = kept.putObject("payload");
        String event = textOrEmpty(delivery, "event");
        if (OutlineWebhookEvents.changesAccess(event)) return objectMapper.writeValueAsBytes(kept);
        copyTexts(about, keptAbout, "id");
        var model = keptAbout.putObject("model");
        var revision = about.path("model").path("revision");
        if (revision.isIntegralNumber() && revision.canConvertToLong()) model.put("revision", revision.longValue());
        copyTexts(
                about.path("model"),
                model,
                "documentId",
                "parentCommentId",
                "collectionId",
                "updatedAt",
                "archivedAt",
                "deletedAt");
        return objectMapper.writeValueAsBytes(kept);
    }

    private static void copyTexts(JsonNode from, ObjectNode to, String... fields) {
        for (String field : fields) {
            JsonNode value = from.path(field);
            if (value.isString()) to.set(field, value);
        }
    }

    private static List<String> resources(JsonNode payload) {
        String event = textOrEmpty(payload, "event");
        if (Resource.reportsDeletion(event) || OutlineWebhookEvents.changesAccess(event)) return List.of();
        JsonNode about = payload.path("payload");
        Resource type = Resource.of(event).orElse(null);
        var resources = new ArrayList<String>();
        String id = textOrEmpty(about, "id");
        if (event.startsWith("comments.")) id = textOrEmpty(about.path("model"), "documentId");
        if (type == Resource.DOCUMENT || event.startsWith("comments.")) {
            if (!id.isBlank()) resources.add(Resource.DOCUMENT.key(id));
            String collection = textOrEmpty(about.path("model"), "collectionId");
            if (!collection.isBlank()) resources.add(Resource.COLLECTION.key(collection));
        } else if (type == Resource.COLLECTION && !id.isBlank()) {
            resources.add(Resource.COLLECTION.key(id));
        }
        return resources;
    }

    public String deriveSubject(JsonNode payload) {
        String subscriptionId = sanitize(textOrEmpty(payload, "webhookSubscriptionId"));
        if (subscriptionId.isEmpty()) {
            subscriptionId = UNKNOWN_TOKEN;
        }
        String event = textOrEmpty(payload, "event");
        String eventToken = OutlineWebhookEvents.SUBSCRIBED_EVENTS.contains(event) ? sanitize(event) : UNKNOWN_TOKEN;
        return SUBJECT_PREFIX + subscriptionId + "." + eventToken;
    }

    public String deriveDedupKey(byte[] body) {
        JsonNode payload = tryParse(body);
        if (payload != null) {
            String deliveryId = textOrEmpty(payload, "id");
            if (!deliveryId.isBlank()) {
                return "outline-" + deliveryId;
            }
        }
        String hex = HexFormat.of().formatHex(sha256(body == null ? new byte[0] : body));
        return "outline-" + hex.substring(0, Math.min(32, hex.length()));
    }

    private static String sanitize(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        return value.replace('.', '~');
    }

    private @Nullable JsonNode tryParse(byte @Nullable [] body) {
        if (body == null || body.length == 0) {
            return null;
        }
        try {
            return objectMapper.readTree(body);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String textOrEmpty(JsonNode node, String field) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return "";
        }
        JsonNode v = node.path(field);
        return v.isMissingNode() || v.isNull() ? "" : v.asString("");
    }

    private static byte[] sha256(byte[] input) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(input);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
