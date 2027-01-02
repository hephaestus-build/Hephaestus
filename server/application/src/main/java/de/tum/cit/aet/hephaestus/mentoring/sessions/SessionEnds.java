package de.tum.cit.aet.hephaestus.mentoring.sessions;

import de.tum.cit.aet.hephaestus.context.evidence.ItemsErased;
import de.tum.cit.aet.hephaestus.context.evidence.Looked;
import de.tum.cit.aet.hephaestus.context.evidence.PersonWorkErased;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.SessionSubject;
import de.tum.cit.aet.hephaestus.mentoring.sessions.ToolDisconnects.DeleteAgain;
import de.tum.cit.aet.hephaestus.mentoring.sessions.ToolDisconnects.ForgetLooks;
import de.tum.cit.aet.hephaestus.mentoring.sessions.ToolDisconnects.ForgetMessage;
import de.tum.cit.aet.hephaestus.mentoring.sessions.ToolDisconnects.ForgetTool;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.ChecksErased;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/** What a session hears of each event that ends something that it holds. */
final class SessionEnds {
    /** Each event here has the workspace in a field {@code workspaceId}. */
    static final List<Class<?>> EVENTS = List.of(
            ForgetTool.class,
            ForgetMessage.class,
            ForgetLooks.class,
            DeleteAgain.class,
            ChecksErased.class,
            PersonWorkErased.class,
            ItemsErased.class,
            SessionSubject.class);

    /** The items that one input names. A session stores each input, so a large collection takes several. */
    private static final int MAX_ITEMS = 1_000;

    private SessionEnds() {}

    /** @param id names the input. A session takes a repeated one once. */
    record Input(String id, Instant at, ObjectNode body) {}

    static void tell(PersonalSessionRuntime runtime, long workspace, String address, List<Input> inputs) {
        for (var input : inputs) {
            try {
                PersonalSessionOperations.tell(
                        runtime.requireClient(), workspace, address, input.id(), input.at(), input.body());
            } catch (ResponseStatusException failure) {
                if (!PersonalSessionOperations.erased(failure)) throw failure;
            }
        }
    }

    /**
     * What one session hears of an event, or nothing if the event is about another session.
     *
     * @param until the end of the looks that an erasure of now counts
     */
    static List<Input> of(Object event, String address, Instant until) {
        return switch (event) {
            case ForgetTool one -> List.of(forget(one));
            case ForgetMessage one -> List.of(unsaid(one));
            case DeleteAgain one -> one.personal().equals(address) ? List.of(deleted(one)) : List.of();
            case ForgetLooks one -> uncopy(one.from(), Objects.requireNonNullElse(one.to(), until), names(one.items()));
            case PersonWorkErased one -> uncopy(one.since(), until, one.looked());
            case ItemsErased one ->
                uncopy(one.since(), Objects.requireNonNullElse(one.to(), until), names(one.items()));
            case ChecksErased one -> uncopy(one.since(), until, names(one.items()));
            case SessionSubject one -> one.session().equals(address) ? List.of(subject(one, until)) : List.of();
            default -> throw new IllegalArgumentException("No session hears of " + event.getClass());
        };
    }

    /** The names of these items in a look, or null for every look. */
    static @Nullable Set<String> names(@Nullable Set<Long> items) {
        return items == null ? null : items.stream().map(Looked::item).collect(Collectors.toUnmodifiableSet());
    }

    /** Each time is new input: a session that heard the same time can have looked at the source again since then. */
    static List<Input> uncopy(Instant from, Instant to, @Nullable Collection<String> items) {
        if (items == null) return List.of(uncopy(from, to));
        var named = List.copyOf(items);
        var inputs = new ArrayList<Input>();
        for (int first = 0; first < named.size(); first += MAX_ITEMS) {
            var input = uncopy(from, to);
            var list = input.body().putArray("items");
            named.subList(first, Math.min(first + MAX_ITEMS, named.size())).forEach(list::add);
            inputs.add(input);
        }
        return inputs;
    }

    private static Input uncopy(Instant from, Instant to) {
        return new Input(
                UUID.randomUUID().toString(),
                to,
                body("uncopy").put("from", from.toString()).put("to", to.toString()));
    }

    private static Input forget(ForgetTool event) {
        return new Input(
                event.id().toString(),
                event.at(),
                body("forget")
                        .put(
                                "connection",
                                PersonalMessagePlaces.conversation(event.workspaceId(), event.connection())
                                        .toString()));
    }

    private static Input unsaid(ForgetMessage event) {
        var place = PersonalMessagePlaces.address(
                        event.workspaceId(), event.connection(), event.channel(), event.message())
                .toString();
        var body = body("unsaid").put("nativeId", place);
        body.putObject("surface")
                .put("kind", "tool")
                .put(
                        "conversation",
                        PersonalMessagePlaces.conversation(event.workspaceId(), event.connection())
                                .toString())
                .put("place", place);
        return new Input(event.id().toString(), event.at(), body);
    }

    private static Input deleted(DeleteAgain event) {
        var body = body("deleted").put("conversation", event.conversation());
        if (event.message() != null) body.put("message", event.message());
        return new Input(event.id().toString(), event.through(), body);
    }

    private static Input subject(SessionSubject event, Instant at) {
        var body = body(event.now() == null ? "erase" : "rename").put("subject", event.subject());
        if (event.now() != null) body.put("now", event.now());
        return new Input(event.id().toString(), at, body);
    }

    private static ObjectNode body(String kind) {
        return JsonNodeFactory.instance.objectNode().put("kind", kind);
    }
}
