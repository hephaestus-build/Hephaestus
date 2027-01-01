package de.tum.cit.aet.hephaestus.mentoring.runtime;

import de.tum.cit.aet.hephaestus.actions.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionClients;
import de.tum.cit.aet.hephaestus.connections.integrations.DirectReplies;
import de.tum.cit.aet.hephaestus.connections.integrations.DirectReplies.Delivery;
import de.tum.cit.aet.hephaestus.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@RequiredArgsConstructor
class SessionReplies {
    private final ConnectionClients clients;
    private final ObjectProvider<Integration<?, ?, ?, ?>> providers;
    private final PersonalMessagePlaces places;
    private final TransactionTemplate transactions;
    private final OutboundEgressGuard egress;

    private static JsonNode refused() {
        return JsonNodeFactory.instance
                .objectNode()
                .put("state", "refused")
                .put("reason", "The original conversation is no longer available.");
    }

    private static JsonNode uncertain() {
        return JsonNodeFactory.instance
                .objectNode()
                .put("state", "uncertain")
                .put("reason", "The tool did not confirm delivery. Check the conversation before trying again.");
    }

    private static JsonNode confirmed(String id) {
        return JsonNodeFactory.instance.objectNode().put("state", "confirmed").put("nativeId", id);
    }

    /** The callback may only refer to the address issued when the question arrived. */
    JsonNode reply(long workspace, long account, JsonNode body) {
        var to = body.path("to");
        if (!"tool".equals(to.path("kind").asString(""))
                || to.size() != 2
                || body.has("answers")
                || body.has("replyTo")) throw new IllegalArgumentException("Invalid personal reply address");
        var placeId = uuid(to, "place");
        var message = uuid(body, "message");
        var key = SessionCalls.text(body, "key");
        Optional<String> text = body.has("text") ? Optional.of(SessionCalls.text(body, "text")) : Optional.empty();
        if (key.length() > 256 || text.filter(value -> value.length() > 40000).isPresent())
            throw new IllegalArgumentException("Invalid personal reply");
        return send(workspace, account, placeId, message, key, text);
    }

    private static UUID uuid(JsonNode node, String name) {
        var value = SessionCalls.text(node, name);
        var id = UUID.fromString(value);
        if (!id.toString().equals(value)) throw new IllegalArgumentException("Invalid personal reply ID");
        return id;
    }

    private JsonNode send(long workspace, long account, UUID placeId, UUID message, String key, Optional<String> text) {
        var place = places.find(workspace, account, placeId).orElse(null);
        if (place == null || (place.removed() && text.isPresent())) return refused();
        if (!egress.deliveryAllowed("personal.reply")) return refused();
        try {
            var client = clients.open(place.receiver());
            var principal = client.principal();
            var provider = providers.stream()
                    .filter(p -> p.provider().equals(principal.integration()))
                    .findFirst()
                    .orElse(null);
            if (provider == null
                    || !(provider.listen() instanceof DirectReplies replies)
                    || !replies.linked(principal, place)) return refused();
            var attempt = places.claim(place, message, key, text.isEmpty());
            if (!attempt.send())
                return switch (attempt.state()) {
                    case "confirmed" -> confirmed(Objects.requireNonNull(attempt.nativeId()));
                    case "sending" -> uncertain();
                    case "removed" ->
                        text.isEmpty()
                                ? confirmed(Objects.requireNonNullElse(attempt.nativeId(), message.toString()))
                                : refused();
                    default -> refused();
                };
            var delivery = new Delivery(key, place, Optional.ofNullable(attempt.nativeId()), text);
            Optional<String> sent;
            try {
                sent = replies.deliver(
                        client,
                        delivery,
                        operation -> transactions.executeWithoutResult(status -> {
                            if (!egress.deliveryAllowed(operation)
                                    || places.find(workspace, account, place.id())
                                            .filter(place::equals)
                                            .isEmpty()
                                    || !replies.linked(principal, place)) throw new SecurityException();
                        }));
            } catch (SecurityException refused) {
                sent = Optional.empty();
            } catch (RuntimeException unknown) {
                // The request may have left. A repeated callback must not post another answer.
                return uncertain();
            }
            places.complete(place, message, key, sent.orElse(null), text.isEmpty());
            return sent.map(SessionReplies::confirmed).orElseGet(SessionReplies::refused);
        } catch (SecurityException unavailable) {
            return refused();
        }
    }
}
