package de.tum.cit.aet.hephaestus.mentoring.together;

import de.tum.cit.aet.hephaestus.connections.integrations.EventRouter.Effect;
import de.tum.cit.aet.hephaestus.connections.integrations.EventRouter.Finding;
import de.tum.cit.aet.hephaestus.connections.integrations.EventRouter.Route;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** The publication retries transport. The item owns the decision and the references that a turn can use. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class SessionDeliveries {
    private final ItemNewsRepository news;
    private final JsonMapper json;

    record Input(
            long connection,
            @Nullable String version,
            Effect effect,
            @Nullable String message,
            @Nullable String parent,
            @Nullable String thread,
            @Nullable Address messageAddress,
            List<Finding> findings) {
        static Input of(Route route) {
            var event = route.source().event();
            return new Input(
                    route.source().cause().receiver().connectionId(),
                    event.version().orElse(null),
                    route.effect(),
                    event.message().orElse(null),
                    event.parent().orElse(null),
                    event.thread().orElse(null),
                    event.messageAddress().orElse(null),
                    route.findings().stream()
                            .sorted(Comparator.comparing(Finding::check)
                                    .thenComparing(Finding::finding)
                                    .thenComparing(Finding::version))
                            .toList());
        }
    }

    /** Re-read on retry. A withdrawn selection cannot deliver to the next connection of the same item. */
    public Optional<ObjectNode> load(SessionWoken wake) {
        var input = json.createObjectNode().put("kind", "wake").put("cause", wake.cause());
        if (!wake.routed()) return Optional.of(input.put("effect", "WAKE"));
        long item = Long.parseLong(wake.session().substring("shared:".length()));
        return news.pending(wake.workspaceId(), item, wake.cause(), wake.id())
                .map(row -> {
                    input.put("seen", row.number()).put("item", Long.toString(item));
                    var stored = Objects.requireNonNull(json.readValue(row.input(), Input.class));
                    input.put("effect", stored.effect().name());
                    if (stored.version() != null) input.put("version", stored.version());
                    if (stored.message() != null) input.put("message", stored.message());
                    var address = stored.messageAddress();
                    if (address != null) {
                        if (!address.item().equals(Long.toString(item)))
                            throw new SecurityException("Wrong message item");
                        input.put("messagePart", address.part())
                                .put("messageMember", address.member().orElseThrow())
                                .put("messageVersion", address.version().orElseThrow());
                    }
                    if (stored.parent() != null) input.put("parent", stored.parent());
                    if (stored.thread() != null) input.put("thread", stored.thread());
                    input.set("findings", json.valueToTree(stored.findings()));
                    return input;
                });
    }

    public Optional<String> question(
            long workspace, long item, long connection, UUID id, String message, String thread, String version) {
        return news.question(workspace, item, id, connection, message, thread, version);
    }

    /** The Review holds the item and its question while admitting the request. */
    public boolean holdsObjection(SessionWoken wake, long item) {
        return news.objection(wake.workspaceId(), item, wake.id(), wake.cause()).isPresent();
    }

    boolean answering(long workspace, long item, long connection, UUID delivery, String cause) {
        return news.answering(workspace, item, delivery, cause, connection);
    }

    public boolean decided(long workspace, long item, UUID id, Instant at) {
        return news.decide(at, workspace, item, id) == 1;
    }
}
