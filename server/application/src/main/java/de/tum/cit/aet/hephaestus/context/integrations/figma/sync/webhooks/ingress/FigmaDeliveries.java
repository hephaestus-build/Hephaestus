package de.tum.cit.aet.hephaestus.context.integrations.figma.sync.webhooks.ingress;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionWebhooks;
import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.integrations.RoutingKeys;
import de.tum.cit.aet.hephaestus.context.connections.integrations.VerifiedEvent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookRoutingProperties;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSignatureVerifier;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaNotice;
import de.tum.cit.aet.hephaestus.context.sync.inbox.EventTypeKey;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEvent;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventProof;
import de.tum.cit.aet.hephaestus.context.sync.inbox.SubjectParser;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Component
@ConditionalOnServerRole
final class FigmaDeliveries implements WebhookSignatureVerifier, SubjectParser, ProviderEventProof {
    static final Set<String> EVENTS = Set.of("FILE_UPDATE", "FILE_COMMENT", "FILE_DELETE");
    private static final Pattern PATH = Pattern.compile("/([A-Za-z0-9_-]{16})/([a-f0-9-]{36})/([a-f0-9-]{36})");
    private final RoutingKeys keys;
    private final JsonMapper json;
    private final ConnectionWebhooks webhooks;

    FigmaDeliveries(WebhookRoutingProperties properties, JsonMapper json, ConnectionWebhooks webhooks) {
        this.keys = new RoutingKeys(properties, "hephaestus-figma-route-key");
        this.json = json;
        this.webhooks = webhooks;
    }

    Optional<RoutingKeys.Key> signingKey() {
        return keys.current();
    }

    static String passcode(RoutingKeys.Key key, String route, UUID hook) {
        return key.mac("figma/" + route + "/" + hook);
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.FIGMA;
    }

    @Override
    public VerificationResult verify(WebhookRequest request) {
        var path = PATH.matcher(request.path());
        if (!path.matches() || request.query() != null) return new VerificationResult.Invalid("unknown-route");
        var key = keys.accepted(path.group(1));
        if (key.isEmpty()) return new VerificationResult.Invalid("unknown-key");
        try {
            String route = path.group(1) + "/" + UUID.fromString(path.group(2));
            UUID hook = UUID.fromString(path.group(3));
            var event = json.readTree(request.body());
            String supplied = event.path("passcode").asString("");
            String expected = passcode(key.orElseThrow(), route, hook);
            if (!MessageDigest.isEqual(
                    expected.getBytes(StandardCharsets.UTF_8), supplied.getBytes(StandardCharsets.UTF_8)))
                return new VerificationResult.Invalid("wrong-passcode");
            String name = event.path("event_type").asString("");
            if (name.equals("PING")) return new VerificationResult.RespondImmediately(200, "text/plain", new byte[0]);
            if (!EVENTS.contains(name)) return new VerificationResult.Invalid("unknown-event");
            String nativeId = number(event, "webhook_id");
            String file = FigmaApi.key(event.path("file_key").asString(""));
            Instant at = Instant.parse(event.path("timestamp").asString(""));
            var clean = json.createObjectNode()
                    .put("event_type", name)
                    .put("webhook_id", nativeId)
                    .put("file_key", file)
                    .put("timestamp", at.toString())
                    .put("hook", hook.toString());
            if (name.equals("FILE_COMMENT")) clean.put("comment_id", number(event, "comment_id"));
            String subject = "figma." + nativeId + "." + name;
            String dedup =
                    key(hook, file, name, name.equals("FILE_COMMENT") ? number(event, "comment_id") : at.toString());
            return new VerificationResult.Verified(
                    () -> dedup,
                    body -> new VerifiedEvent(
                            subject, new VerifiedEvent.Subscription(nativeId, route), false, List.of(file)),
                    () -> json.writeValueAsBytes(clean),
                    true);
        } catch (IllegalArgumentException | DateTimeParseException | JacksonException malformed) {
            return new VerificationResult.Invalid("invalid-delivery");
        }
    }

    static String key(UUID hook, String file, String event, String change) {
        return "figma-"
                + new CanonicalDigest()
                        .add(hook.toString())
                        .add(file)
                        .add(event)
                        .add(change)
                        .hex();
    }

    private static String number(JsonNode node, String field) {
        String id = node.path(field).asString("");
        if (!id.matches("[0-9]{1,30}")) throw new IllegalArgumentException();
        return id;
    }

    @Override
    public boolean owns(String subject) {
        return subject.startsWith("figma.");
    }

    @Override
    public EventTypeKey parse(String subject) {
        String[] parts = subject.split("[.]", -1);
        if (parts.length != 3 || !owns(subject) || !parts[1].matches("[0-9]{1,30}") || !EVENTS.contains(parts[2]))
            throw new IllegalArgumentException("Invalid Figma subject");
        return new EventTypeKey(kind(), "file");
    }

    @Override
    public Event.@Nullable Connection prove(@Nullable Long workspaceId, ProviderEvent event) {
        Long connection = event.details().connectionId();
        if (workspaceId == null
                || connection == null
                || !(event.details().sender() instanceof ProviderEvent.Subscription sender)) return null;
        var body = json.readTree(event.contentAsText());
        var stored = webhooks.find(workspaceId, connection);
        var nativeId = number(body, "webhook_id");
        if (!stored.admits(nativeId, sender.route())) return null;
        String name = body.path("event_type").asString("");
        String file = FigmaApi.key(body.path("file_key").asString(""));
        if (!event.subject().equals("figma." + nativeId + "." + name)) return null;
        var subscription = stored.hooks().stream()
                .filter(h -> h.nativeId().equals(nativeId)
                        && h.id().toString().equals(body.path("hook").asString("")))
                .findFirst()
                .map(WebhookSet.Hook::subscription);
        if (subscription.isEmpty()) return null;
        var fields = subscription.orElseThrow().split("/", 3);
        if (fields.length != 3
                || !fields[2].equals(name.equals("FILE_DELETE") ? "FILE_UPDATE" : name)
                || (fields[1].startsWith("file:") && !fields[1].equals("file:" + file))) return null;
        return new FigmaNotice(
                UUID.fromString(fields[0]),
                fields[1],
                name,
                file,
                name.equals("FILE_COMMENT") ? Optional.of(number(body, "comment_id")) : Optional.empty(),
                Instant.parse(body.path("timestamp").asString("")));
    }
}
