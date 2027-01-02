package de.tum.cit.aet.hephaestus.context.sync.inbox;

import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventHandler;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventHandler.Answer;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DeliveryId;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventRouter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventRouter.Routing;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.State;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation.Cause;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation.Observed;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.springframework.modulith.NamedInterface;
import org.springframework.transaction.support.TransactionTemplate;

/** The verified inbox owns ordering, retries and the step receipt. A refused route rolls back its claim. */
@RequiredArgsConstructor
@NamedInterface(name = "spi", propagate = false)
public final class IntegrationEvents<E> {
    private final Integration<?, ?, E, ?> integration;
    private final Function<Event, E> decode;
    private final TransactionTemplate transactions;
    private final Routing routing;
    private final Function<Receiver, ConnectionClient> open;

    /** Apply a verified removal locally even if the workspace cannot open a client.
     * Claim refresh writes with steps.claim(name). Returning empty ends the event without routing. */
    @FunctionalInterface
    @NamedInterface(name = "spi", propagate = false)
    public interface Refresh<E> {
        Optional<E> apply(Receiver receiver, Event delivery, E payload, EventSteps steps);
    }

    public Answer handle(EventHandler handler, Event event, EventSteps steps, Refresh<E> refresh) {
        if (!integration.provider().equals(event.tool())
                || !handler.tool().equals(event.tool())
                || !handler.eventName().equals(event.name()))
            throw new IllegalArgumentException("Wrong event for this integration");
        var receiver =
                new Receiver(Objects.requireNonNull(event.workspaceId()), Objects.requireNonNull(event.connectionId()));
        var refreshed = refresh.apply(receiver, event, decode.apply(event), steps);
        if (refreshed.isEmpty()) return new Answer.Done();
        return deliver(integration, refreshed.orElseThrow(), event, steps, transactions, routing, open);
    }

    /** A provider can report the same comment in two different deliveries. */
    private static String cause(Receiver receiver, Observation fact, DeliveryId delivery, int index) {
        if (fact.item() != null
                && fact.type().equals(EventType.COMMENT_ADDED)
                && fact.message().isPresent())
            return "message:"
                    + new CanonicalDigest()
                            .add(Long.toString(receiver.workspaceId()))
                            .add(Long.toString(receiver.connectionId()))
                            .add(fact.item())
                            .addNullable(fact.thread().orElse(null))
                            .add(fact.message().orElseThrow().value())
                            .hex();
        return "inbox:" + delivery.value() + ":" + index;
    }

    /** For a verified delivery whose native writer already claimed and committed its refresh. */
    public static <E> Answer deliver(
            Integration<?, ?, E, ?> integration,
            E payload,
            Event event,
            EventSteps steps,
            TransactionTemplate transactions,
            Routing routing,
            Function<Receiver, ConnectionClient> open) {
        if (!integration.provider().equals(event.tool())) throw new SecurityException("Wrong integration");
        var receiver =
                new Receiver(Objects.requireNonNull(event.workspaceId()), Objects.requireNonNull(event.connectionId()));
        var id = new DeliveryId(Long.toString(steps.eventId()));
        var listen = integration.listen();
        List<Observation> observations = List.copyOf(listen.translate(payload));
        var kinds = integration.read().parts().kinds().values();
        if (observations.stream().anyMatch(value -> kinds.stream().noneMatch(kind -> kind.reports(value.type()))))
            throw new IllegalStateException("The integration reported an undeclared event");
        if (observations.isEmpty()) return new Answer.Done();
        var client = open.apply(receiver);
        var principal = client.principal();
        if (!principal.integration().equals(integration.provider())
                || !client.receiver().equals(receiver)) throw new SecurityException("Wrong receiving connection");
        var current = observations.stream()
                .map(value -> value.address() == Observation.Address.DIRECT
                        ? Optional.<State>empty()
                        : integration.current(client, Objects.requireNonNull(value.item()), value.thread()))
                .toList();
        var observed = new ArrayList<Observed>();
        for (int i = 0; i < observations.size(); i++) {
            var fact = observations.get(i);
            var cause = new Cause(receiver, Optional.empty(), cause(receiver, fact, id, i), event.receivedAt());
            var source = new Observed(cause, Optional.of(id), fact);
            observed.add(source);
            if (fact.newContent()
                    && current.get(i)
                            .map(State::version)
                            .filter(v -> fact.version().filter(v::equals).isPresent())
                            .isPresent()) routing.capture(source);
        }
        boolean late = steps.isTooLateToRespond();
        if (observed.stream().anyMatch(source -> source.event().address() == Observation.Address.DIRECT)) {
            if (observed.size() != 1) throw new IllegalStateException("A direct message needs its own delivery");
            var source = observed.getFirst();
            var facts = Objects.requireNonNull(
                    transactions.execute(ignored -> routing.facts(source, principal, Optional.empty())));
            var routes = EventRouter.decide(source, facts, late);
            EventRouter.unanswered(source, facts, late).ifPresent(steps::unanswered);
            // A session call can outlive the connection lock. The inbox retries the same cause until it has a receipt.
            for (var route : routes) {
                if (route.to() != EventRouter.Destination.PERSONAL)
                    throw new SecurityException("Invalid direct message route");
                if (route.effect() == EventRouter.Effect.TURN
                        || source.event().type().equals(EventType.COMMENT_EDITED)
                        || source.event().type().equals(EventType.COMMENT_REMOVED))
                    routing.direct(new Observation.DirectMessage(
                            route.account().orElseThrow(),
                            source,
                            principal.team(),
                            listen.direct(payload, source.event())));
            }
            transactions.executeWithoutResult(ignored -> steps.claimEvent());
            return new Answer.Done();
        }
        transactions.executeWithoutResult(ignored -> {
            if (!steps.claimEvent()) return;
            for (int index = 0; index < observed.size(); index++) {
                var source = observed.get(index);
                var state = current.get(index);
                var facts = routing.facts(source, principal, state);
                EventRouter.unanswered(source, facts, late).ifPresent(steps::unanswered);
                if (facts.readable() && source.event().newContent()) routing.record(source, principal);
                EventRouter.decide(source, facts, late).forEach(route -> routing.apply(route, principal, state));
            }
        });
        return new Answer.Done();
    }
}
