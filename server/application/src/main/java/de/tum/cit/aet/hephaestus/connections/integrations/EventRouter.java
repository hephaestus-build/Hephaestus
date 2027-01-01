package de.tum.cit.aet.hephaestus.connections.integrations;

import de.tum.cit.aet.hephaestus.connections.integrations.Observation.Actor;
import de.tum.cit.aet.hephaestus.connections.integrations.Observation.Address;
import de.tum.cit.aet.hephaestus.connections.integrations.Observation.Observed;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.modulith.NamedInterface;

/** All facts refer to the current connection. A note is a reference for a later turn. */
@NamedInterface(name = "integrations", propagate = false)
public final class EventRouter {
    private EventRouter() {}

    @NamedInterface(name = "integrations", propagate = false)
    public record Finding(String check, String finding, String version) {}

    @NamedInterface(name = "integrations", propagate = false)
    public record Facts(
            boolean current,
            boolean readable,
            boolean silent,
            boolean reviewEnabled,
            boolean discussionOpen,
            boolean ownMessage,
            boolean canUndoReaction,
            Optional<Long> account,
            Set<Finding> findings,
            Set<String> automations) {
        public Facts {
            findings = Set.copyOf(findings);
            automations = Set.copyOf(automations);
        }
    }

    @NamedInterface(name = "integrations", propagate = false)
    public enum Destination {
        SHARED,
        PERSONAL,
        REVIEW,
        AUTOMATION
    }

    @NamedInterface(name = "integrations", propagate = false)
    public enum Effect {
        NOTE,
        TURN,
        REVIEW,
        RECHECK,
        CLARIFY,
        WAKE
    }

    @NamedInterface(name = "integrations", propagate = false)
    public record Route(
            Observed source,
            Destination to,
            Effect effect,
            Optional<Long> account,
            Optional<Finding> finding,
            Optional<String> automation,
            boolean acknowledge) {}

    public static List<Route> decide(Observed source, Facts facts) {
        return decide(source, facts, false);
    }

    /** A replay can still supply context even after its window for answering has closed. */
    public static List<Route> decide(Observed source, Facts facts, boolean late) {
        var event = source.event();
        if (!facts.readable() || facts.ownMessage() || event.actor() == Actor.SELF) return List.of();
        boolean respond = !late && facts.current() && !facts.silent() && event.actor() == Actor.PERSON;
        boolean message = event.kind() == Observation.Kind.MESSAGE_ADDED;
        boolean addressed = event.address() == Address.MENTION || event.address() == Address.REPLY_TO_US;
        boolean question = message && respond && (addressed || event.address() == Address.DIRECT);
        if (event.address() == Address.DIRECT || event.address() == Address.PRIVATE_DRAFT) {
            if (facts.account().isEmpty()) return List.of();
            return List.of(new Route(
                    source,
                    Destination.PERSONAL,
                    respond && message ? Effect.TURN : Effect.NOTE,
                    facts.account(),
                    Optional.empty(),
                    Optional.empty(),
                    question && facts.canUndoReaction()));
        }
        var result = new ArrayList<Route>();
        boolean closed = event.kind() == Observation.Kind.STATE
                && (event.state().equals("closed") || event.state().equals("merged"));
        Effect effect = Effect.NOTE;
        if (respond) {
            effect = switch (event.kind()) {
                case OPENED, VERSION -> facts.reviewEnabled() ? Effect.REVIEW : Effect.NOTE;
                case MESSAGE_ADDED -> {
                    if (!addressed) yield Effect.NOTE;
                    if (event.address() != Address.REPLY_TO_US
                            || facts.findings().isEmpty()) yield Effect.TURN;
                    yield facts.findings().size() == 1 ? Effect.RECHECK : Effect.CLARIFY;
                }
                case STATE -> closed && facts.discussionOpen() ? Effect.TURN : Effect.NOTE;
                default -> Effect.NOTE;
            };
        }
        result.add(new Route(
                source,
                effect == Effect.REVIEW ? Destination.REVIEW : Destination.SHARED,
                effect,
                Optional.empty(),
                effect == Effect.RECHECK ? facts.findings().stream().findFirst() : Optional.empty(),
                Optional.empty(),
                question && facts.canUndoReaction()));
        if (facts.account().isPresent() && event.actor() == Actor.PERSON)
            result.add(new Route(
                    source,
                    Destination.PERSONAL,
                    closed && respond ? Effect.TURN : Effect.NOTE,
                    facts.account(),
                    Optional.empty(),
                    Optional.empty(),
                    false));
        if (respond)
            facts.automations().stream()
                    .sorted()
                    .forEach(id -> result.add(new Route(
                            source,
                            Destination.AUTOMATION,
                            Effect.WAKE,
                            Optional.empty(),
                            Optional.empty(),
                            Optional.of(id),
                            false)));
        return List.copyOf(result);
    }

    /** Completion is a decision of Reviews. A webhook that reports our own review cannot make the same turn. */
    public static List<Route> reviewed(Observed completion, Facts facts) {
        if (!facts.readable() || facts.silent() || !facts.current()) return List.of();
        var routes = new ArrayList<Route>();
        if (completion.event().address() == Address.SHARED)
            routes.add(new Route(
                    completion,
                    Destination.SHARED,
                    Effect.TURN,
                    Optional.empty(),
                    Optional.empty(),
                    Optional.empty(),
                    false));
        if (facts.account().isPresent())
            routes.add(new Route(
                    completion,
                    Destination.PERSONAL,
                    Effect.TURN,
                    facts.account(),
                    Optional.empty(),
                    Optional.empty(),
                    false));
        return List.copyOf(routes);
    }
}
