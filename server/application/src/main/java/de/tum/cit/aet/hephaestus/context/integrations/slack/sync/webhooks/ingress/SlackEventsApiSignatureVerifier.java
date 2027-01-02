package de.tum.cit.aet.hephaestus.context.integrations.slack.sync.webhooks.ingress;

import de.tum.cit.aet.hephaestus.accounts.identities.apps.WebhookRegistrations;
import de.tum.cit.aet.hephaestus.accounts.identities.apps.WebhookRegistrations.Registration;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSignatureVerifier;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackSubjectKeyDeriver;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Checks what Slack sends: the events of a team at {@code /webhooks/slack/{app}}, and a click on a button of Hephaestus at
 * {@code /webhooks/slack/{app}/interactivity}. Slack configures the two addresses apart.
 */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
public class SlackEventsApiSignatureVerifier implements WebhookSignatureVerifier {

    private static final String CLICKS = "/interactivity";

    private static final String HEADER_TIMESTAMP = "X-Slack-Request-Timestamp";
    private static final String HEADER_SIGNATURE = "X-Slack-Signature";

    private final WebhookRegistrations registrations;
    private final ObjectMapper objectMapper;
    private final SlackSubjectKeyDeriver deriver;

    public SlackEventsApiSignatureVerifier(
            WebhookRegistrations registrations, ObjectMapper objectMapper, SlackSubjectKeyDeriver deriver) {
        this.registrations = registrations;
        this.objectMapper = objectMapper;
        this.deriver = deriver;
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.SLACK;
    }

    /** Each Slack app has its own signing secret, which an admin stores. */
    @Override
    public boolean readsStoredKey() {
        return true;
    }

    @Override
    public VerificationResult verify(WebhookRequest request) {
        String path = request.path();
        boolean click = path.endsWith(CLICKS);
        String address = click ? path.substring(0, path.length() - CLICKS.length()) : path;
        if (address.length() != 37 || !address.startsWith("/"))
            return new VerificationResult.Invalid("unknown-address");
        UUID app;
        try {
            app = UUID.fromString(address.substring(1));
        } catch (IllegalArgumentException malformed) {
            return new VerificationResult.Invalid("unknown-address");
        }
        if (!address.equals("/" + app)) return new VerificationResult.Invalid("unknown-address");
        var registration = registrations.find(app).orElse(null);
        if (registration == null || !app.equals(registration.appId()))
            return new VerificationResult.Invalid("unknown-address");
        var verification = new SlackSignatureVerifier(registration.signingSecret())
                .check(
                        header(request.headers(), HEADER_TIMESTAMP),
                        header(request.headers(), HEADER_SIGNATURE),
                        request.body(),
                        Instant.now().getEpochSecond());
        return switch (verification.status()) {
            case VALID ->
                click ? verifiedClick(registration, request.body()) : verifiedEnvelope(registration, request.body());
            case MISSING_SIGNATURE -> new VerificationResult.MissingSignature();
            case STALE_TIMESTAMP -> new VerificationResult.StaleTimestamp(verification.driftSeconds());
            case INVALID -> new VerificationResult.Invalid("slack-signature-mismatch");
        };
    }

    private VerificationResult verifiedEnvelope(Registration app, byte[] body) {
        JsonNode root;
        try {
            root = objectMapper.readTree(body);
        } catch (Exception e) {
            // The signature is good. The pipeline refuses the body, so it does not count as a refused signature.
            return verified(app.appId(), body);
        }
        if ("url_verification".equals(root.path("type").asString(""))) {
            return new VerificationResult.RespondImmediately(
                    200,
                    "text/plain; charset=utf-8",
                    root.path("challenge").asString("").getBytes(StandardCharsets.UTF_8));
        }
        if (!app.nativeAppId().equals(root.path("api_app_id").asString("")))
            return new VerificationResult.Invalid("wrong-app");
        // The inbox derives its subject and any failure record from this envelope, even when ingest is disabled.
        var event = root.path("event");
        String type = event.path("type").asString("");
        if ("message".equals(type)) {
            var reduced = messageEnvelope(root, event);
            return new VerificationResult.Verified(
                    () -> app.appId() + ":" + deriver.deriveDedupKey(body),
                    value -> deriver.read(app.appId(), value),
                    () -> objectMapper.writeValueAsBytes(reduced),
                    false);
        }
        if ("user_change".equals(type)) {
            var reduced = objectMapper.createObjectNode().put("team_id", SlackSubjectKeyDeriver.teamId(root));
            var user = reduced.putObject("event").put("type", type).putObject("user");
            scalars(event.path("user"), user, "id", "deleted", "is_restricted", "is_ultra_restricted");
            return new VerificationResult.Verified(
                    () -> app.appId() + ":" + deriver.deriveDedupKey(body),
                    value -> deriver.read(app.appId(), value),
                    () -> objectMapper.writeValueAsBytes(reduced),
                    false);
        }
        if (type.startsWith("reaction_") || type.startsWith("file_")) {
            var reduced = objectMapper.createObjectNode().put("team_id", SlackSubjectKeyDeriver.teamId(root));
            var notice = reduced.putObject("event").put("type", type);
            var item = event.path("item");
            if (type.startsWith("reaction_")
                    && "message".equals(item.path("type").asString(""))) {
                notice.putObject("item")
                        .put("channel", item.path("channel").asString(""))
                        .put("ts", item.path("ts").asString(""));
            } else if (type.startsWith("file_")) {
                notice.put(
                        "file_id",
                        event.path("file_id")
                                .asString(event.path("file").path("id").asString("")));
            }
            return new VerificationResult.Verified(
                    () -> app.appId() + ":" + deriver.deriveDedupKey(body),
                    value -> deriver.read(app.appId(), value),
                    () -> objectMapper.writeValueAsBytes(reduced),
                    false);
        }
        return verified(app.appId(), body);
    }

    /** Keep routing and the current message. Slack can include another person's words and files in each nested copy. */
    private ObjectNode messageEnvelope(JsonNode root, JsonNode event) {
        var kept = objectMapper.createObjectNode();
        scalars(root, kept, "type", "event_id", "team_id");
        if (!root.has("team_id")) kept.put("team_id", SlackSubjectKeyDeriver.teamId(root));
        var delivery = kept.putObject("event");
        scalars(
                event,
                delivery,
                "type",
                "channel",
                "channel_type",
                "subtype",
                "ts",
                "thread_ts",
                "event_ts",
                "user",
                "bot_id");
        // Slack keeps the place of a deleted message that has replies, and sends its deletion as a change. From here on
        // both are one deletion, so each reader and a suspended workspace take them alike.
        boolean emptied = "message_changed".equals(event.path("subtype").asString(""))
                && "tombstone".equals(event.path("message").path("subtype").asString(""));
        if (emptied) delivery.put("subtype", "message_deleted");
        switch (delivery.path("subtype").asString("")) {
            case "message_deleted" -> {
                if (emptied)
                    delivery.put("deleted_ts", event.path("message").path("ts").asString(""));
                else scalars(event, delivery, "deleted_ts");
                var previous = event.path("previous_message");
                var old = delivery.putObject("previous_message");
                scalars(previous, old, "ts", "channel", "thread_ts", "user", "bot_id");
                if (emptied && !old.has("thread_ts")) scalars(event.path("message"), old, "thread_ts");
                // Admission matches deletions of the app's own answers before it acknowledges Slack.
                if (previous.has("metadata")
                        && event.path("channel").asString("").startsWith("D")) {
                    var metadata = previous.path("metadata");
                    var marker = old.putObject("metadata");
                    scalars(metadata, marker, "event_type");
                    scalars(metadata.path("event_payload"), marker.putObject("event_payload"), "v", "kind", "key");
                }
            }
            case "message_changed" -> {
                var current = event.path("message");
                var changed = delivery.putObject("message");
                scalars(current, changed, "subtype", "ts", "thread_ts", "user", "bot_id");
                if (!current.has("bot_id")) scalars(current, changed, "text");
                if (current.has("edited")) scalars(current.path("edited"), changed.putObject("edited"), "ts");
            }
            default -> {
                if (!event.has("bot_id")) scalars(event, delivery, "text");
                if ("im".equals(event.path("channel_type").asString(""))
                        && !event.path("files").isEmpty()) delivery.put("has_files", true);
            }
        }
        return kept;
    }

    private static void scalars(JsonNode source, ObjectNode kept, String... names) {
        for (String name : names) {
            var field = source.path(name);
            if (field.isValueNode()) kept.set(name, field);
            else if (!field.isMissingNode()) kept.putNull(name);
        }
    }

    /** Slack sends a click as a form with the JSON in the field {@code payload}, and wants 200. */
    private VerificationResult.Verified verifiedClick(Registration app, byte[] form) {
        byte[] click = payload(new String(form, StandardCharsets.UTF_8)).getBytes(StandardCharsets.UTF_8);
        return new VerificationResult.Verified(
                () -> app.appId() + ":" + deriver.deriveClickKey(click),
                value -> {
                    if (!app.nativeAppId().equals(value.path("api_app_id").asString("")))
                        throw new IllegalArgumentException("Unexpected Slack app");
                    return deriver.readClick(app.appId(), value);
                },
                () -> click,
                true);
    }

    private static String payload(String form) {
        for (String field : form.split("&", -1)) {
            if (field.startsWith("payload=")) {
                try {
                    return URLDecoder.decode(field.substring("payload=".length()), StandardCharsets.UTF_8);
                } catch (IllegalArgumentException malformed) {
                    // The signature is good. The pipeline refuses the empty content.
                    return "";
                }
            }
        }
        return "";
    }

    private VerificationResult.Verified verified(UUID app, byte[] body) {
        return new VerificationResult.Verified(
                () -> app + ":" + deriver.deriveDedupKey(body), value -> deriver.read(app, value));
    }

    private static @Nullable String header(@Nullable Map<String, String> headers, String name) {
        if (headers == null) {
            return null;
        }
        String direct = headers.get(name);
        if (direct != null) {
            return direct;
        }
        for (var entry : headers.entrySet()) {
            if (entry.getKey() != null && entry.getKey().equalsIgnoreCase(name)) {
                return entry.getValue();
            }
        }
        return null;
    }
}
