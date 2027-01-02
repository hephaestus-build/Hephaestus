package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import de.tum.cit.aet.hephaestus.context.connections.integrations.EventRouter.Effect;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventRouter.Finding;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventRouter.Route;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.MessageId;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderVersion;
import de.tum.cit.aet.hephaestus.context.queries.ObservedItems;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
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
    private final ObservedItems items;
    private final JsonMapper json;

    record Input(
            long connection,
            @Nullable ProviderVersion version,
            Effect effect,
            @Nullable MessageId message,
            @Nullable MessageId parent,
            @Nullable String thread,
            @Nullable Address messageAddress,
            List<Finding> findings,
            boolean removed,
            boolean onItem,
            @Nullable Long event,
            @Nullable Instant at,
            String session) {
        /**
         * @param session the session that gets it, as the wake names it
         * @param onItem whether the thread of the message is a comment on the item itself. The record also keeps the
         *     stored event and the time when it arrived.
         */
        static Input of(Route route, String session, boolean onItem) {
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
                                    .thenComparing(finding -> finding.version().value()))
                            .toList(),
                    event.kind() == Observation.Kind.MESSAGE_REMOVED,
                    onItem,
                    route.source()
                            .delivery()
                            .map(delivery -> Long.valueOf(delivery.value()))
                            .orElse(null),
                    route.source().cause().at(),
                    session);
        }
    }

    /** Re-read on retry. A withdrawn selection cannot deliver to the next connection of the same item. */
    public Optional<ObjectNode> load(SessionWoken wake) {
        var input = json.createObjectNode().put("kind", "wake").put("cause", wake.cause());
        Long item = wake.item();
        if (item == null) return Optional.of(input.put("effect", "WAKE"));
        return news.pending(wake.workspaceId(), item, wake.cause(), wake.id()).map(row -> {
            input.put("seen", row.number()).put("item", Long.toString(item));
            var stored = Objects.requireNonNull(json.readValue(row.input(), Input.class));
            input.put("effect", stored.effect().name());
            if (stored.version() != null) input.put("version", stored.version().value());
            if (stored.message() != null) input.put("message", stored.message().value());
            var address = stored.messageAddress();
            if (address != null) {
                if (!address.item().equals(Long.toString(item))) throw new SecurityException("Wrong message item");
                input.put("messagePartType", address.partType().orElseThrow().wire())
                        .put("messagePartKey", address.partKey().orElseThrow())
                        .put("messageVersion", address.version().orElseThrow());
            }
            if (stored.parent() != null) input.put("parent", stored.parent().value());
            if (stored.thread() != null) input.put("thread", stored.thread());
            if (stored.removed()) input.put("removed", true);
            if (stored.onItem()) input.put("onItem", true);
            input.set("findings", json.valueToTree(stored.findings()));
            return input;
        });
    }

    public record Question(UUID id, String cause, Optional<UUID> firstDelivery, Optional<String> refusedCall) {
        /** Transport can replay the first refusal. Only a different call is the model's next answer. */
        public boolean refusedBefore(String call) {
            return refusedCall
                    .filter(previous -> !previous.equals(CanonicalDigest.sha256Hex(call)))
                    .isPresent();
        }
    }

    /** The caller holds the question until it has decided whether to send the answer. */
    public void refused(long workspace, long item, UUID id, String call) {
        if (news.refuse(workspace, item, id, CanonicalDigest.sha256Hex(call)) != 1)
            throw new IllegalStateException("Question changed");
    }

    public Optional<Question> question(
            long workspace,
            long item,
            long connection,
            UUID id,
            MessageId message,
            String thread,
            ProviderVersion version) {
        return news.question(workspace, item, id, connection, message.value(), thread, version.value())
                .map(row -> new Question(
                        id,
                        row.cause(),
                        Optional.ofNullable(row.firstDelivery()),
                        Optional.ofNullable(row.refusedCall())));
    }

    /** The Review holds the item and its question while admitting the request. */
    public boolean holdsObjection(SessionWoken wake, long item) {
        return items.holdActingConnection(wake.workspaceId(), item)
                .flatMap(connection -> news.objection(wake.workspaceId(), item, wake.id(), wake.cause(), connection))
                .isPresent();
    }

    boolean answering(long workspace, long item, long connection, UUID delivery, String cause) {
        return news.answering(workspace, item, delivery, cause, connection);
    }

    /** True if this call decided it. A repeated call changes nothing. */
    public boolean decided(long workspace, long item, UUID id, Instant at) {
        return news.decide(at, workspace, item, id) == 1;
    }

    /** The stored event that brought the question, if it was one. */
    public Optional<Long> eventOf(long workspace, long item, UUID id) {
        return news.delivery(workspace, item, id)
                .map(input -> json.readValue(input, Input.class).event());
    }

    /** When the question arrived. Empty for a later edit of it: its first answer counts once. */
    public Optional<Instant> askedAt(long workspace, long item, UUID id) {
        return news.firstQuestion(workspace, item, id)
                .map(input -> json.readValue(input, Input.class).at());
    }

    /**
     * When the oldest question arrived that has no end yet, of those that Hephaestus can answer now. A question whose
     * session waits for a budget, a model or its workspace is not one of them.
     */
    public Optional<Instant> oldestQuestion() {
        return news.oldestQuestion();
    }
}
