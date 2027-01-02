package de.tum.cit.aet.hephaestus.context.connections.integrations;

import de.tum.cit.aet.hephaestus.context.connections.contract.Unanswered;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.State;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation.Actor;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation.Observed;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Principal;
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
    public interface Routing {
        EventRouter.Facts facts(Observed event, Principal principal, Optional<State> current);

        void capture(Observed event);

        void apply(EventRouter.Route route, Principal principal, Optional<State> current);

        void direct(Observation.DirectMessage message);
    }

    @NamedInterface(name = "integrations", propagate = false)
    public record Finding(String check, String finding, ProviderVersion version) {}

    /** @param off why Hephaestus may not write here, or empty when it may */
    @NamedInterface(name = "integrations", propagate = false)
    public record Facts(
            boolean current,
            boolean readable,
            Optional<Unanswered> off,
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
            Set<Finding> findings,
            Optional<String> automation,
            boolean acknowledge) {
        public Route {
            findings = Set.copyOf(findings);
        }

        public Optional<Finding> finding() {
            return findings.size() == 1 ? findings.stream().findFirst() : Optional.empty();
        }
    }

    /** Why a message to Hephaestus gets no answer. Empty if it gets one, or if nobody asked anything. */
    public static Optional<Unanswered> unanswered(Observed source, Facts facts, boolean late) {
        var event = source.event();
        boolean asked = switch (event.kind()) {
            case MESSAGE_ADDED -> event.address() != Address.SHARED && event.address() != Address.PRIVATE_DRAFT;
            case MESSAGE_EDITED -> event.address() == Address.MENTION || event.address() == Address.REPLY_TO_US;
            default -> false;
        };
        if (!asked || event.actor() != Actor.PERSON || facts.ownMessage()) return Optional.empty();
        if (facts.off().isPresent()) return facts.off();
        if (!facts.readable())
            return Optional.of(event.address() == Address.DIRECT ? Unanswered.NOT_LINKED : Unanswered.NOT_AVAILABLE);
        if (late) return Optional.of(Unanswered.TOO_LATE);
        return facts.current() ? Optional.empty() : Optional.of(Unanswered.OLD_VERSION);
    }

    public static List<Route> decide(Observed source, Facts facts) {
        return decide(source, facts, false);
    }

    /** A replay can still supply context even after its window for answering has closed. */
    public static List<Route> decide(Observed source, Facts facts, boolean late) {
        var event = source.event();
        if (!facts.readable() || facts.ownMessage() || event.actor() == Actor.SELF) return List.of();
        boolean live = !late && facts.current() && event.actor() == Actor.PERSON;
        boolean respond = live && facts.off().isEmpty();
        boolean message = event.kind() == Observation.Kind.MESSAGE_ADDED
                || (event.kind() == Observation.Kind.MESSAGE_EDITED && event.address() != Address.DIRECT);
        boolean addressed = event.address() == Address.MENTION || event.address() == Address.REPLY_TO_US;
        boolean question = message && respond && (addressed || event.address() == Address.DIRECT);
        if (event.address() == Address.DIRECT || event.address() == Address.PRIVATE_DRAFT) {
            if (facts.account().isEmpty()) return List.of();
            return List.of(new Route(
                    source,
                    Destination.PERSONAL,
                    respond && message ? Effect.TURN : Effect.NOTE,
                    facts.account(),
                    Set.of(),
                    Optional.empty(),
                    question && facts.canUndoReaction()));
        }
        var result = new ArrayList<Route>();
        boolean closed = event.kind() == Observation.Kind.STATE
                && (event.state().equals("closed") || event.state().equals("merged"));
        Effect effect = Effect.NOTE;
        boolean reviewed = event.kind() == Observation.Kind.OPENED
                || event.kind() == Observation.Kind.READY
                || event.kind() == Observation.Kind.VERSION;
        if (reviewed) {
            // A Review runs also where Hephaestus may not comment.
            if (live && facts.reviewEnabled()) effect = Effect.REVIEW;
        } else if (respond) {
            effect = switch (event.kind()) {
                case MESSAGE_ADDED, MESSAGE_EDITED -> {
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
                facts.findings(),
                Optional.empty(),
                question && facts.canUndoReaction()));
        if (facts.account().isPresent() && event.actor() == Actor.PERSON)
            result.add(new Route(
                    source,
                    Destination.PERSONAL,
                    closed && live ? Effect.TURN : Effect.NOTE,
                    facts.account(),
                    Set.of(),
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
                            Set.of(),
                            Optional.of(id),
                            false)));
        return List.copyOf(result);
    }
}
