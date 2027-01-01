package de.tum.cit.aet.hephaestus.connections.inbox;

import de.tum.cit.aet.hephaestus.connections.contract.Event;
import de.tum.cit.aet.hephaestus.connections.contract.EventHandler;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.connections.integrations.EventRouter;
import de.tum.cit.aet.hephaestus.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.connections.integrations.Integration.State;
import de.tum.cit.aet.hephaestus.connections.integrations.Observation;
import de.tum.cit.aet.hephaestus.connections.integrations.Observation.Cause;
import de.tum.cit.aet.hephaestus.connections.integrations.Observation.Observed;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Principal;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Receiver;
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
public abstract class IntegrationEvents<E> implements EventHandler {
    private final Integration<?, ?, E, ?> integration;
    private final Function<Event, E> decode;
    private final TransactionTemplate transactions;
    private final Routing routing;

    @NamedInterface(name = "spi", propagate = false)
    public interface Routing {
        ConnectionClient client(Receiver receiver);

        EventRouter.Facts facts(Observed event, Principal principal, Optional<State> current);

        void apply(EventRouter.Route route, Principal principal);
    }

    /** Apply a verified removal locally even if the workspace cannot open a client.
     * Claim refresh writes with steps.claim(name). Returning empty ends the event without routing. */
    protected abstract Optional<E> refresh(Receiver receiver, Event delivery, E payload, EventSteps steps);

    @Override
    public final String tool() {
        return integration.provider();
    }

    @Override
    public final Answer handle(Event event, EventSteps steps) {
        if (!integration.connect().provider().equals(event.tool())
                || !eventName().equals(event.name()))
            throw new IllegalArgumentException("Wrong event for this integration");
        var receiver =
                new Receiver(Objects.requireNonNull(event.workspaceId()), Objects.requireNonNull(event.connectionId()));
        String id = Long.toString(steps.eventId());
        var refreshed = refresh(receiver, event, decode.apply(event), steps);
        if (refreshed.isEmpty()) return new Answer.Done();
        var listen = integration.listen();
        List<Observation> observations = List.copyOf(listen.translate(refreshed.orElseThrow()));
        if (observations.stream().anyMatch(value -> !listen.reports().contains(value.kind())))
            throw new IllegalStateException("The integration reported an undeclared event");
        if (observations.isEmpty()) return new Answer.Done();
        var client = routing.client(receiver);
        var principal = client.principal();
        if (!principal.integration().equals(tool()) || !client.receiver().equals(receiver))
            throw new SecurityException("Wrong receiving connection");
        var current = observations.stream()
                .map(value -> value.address() == Observation.Address.DIRECT
                        ? Optional.<State>empty()
                        : integration.current(client, Objects.requireNonNull(value.item()), value.thread()))
                .toList();
        boolean late = steps.isTooLateToRespond();
        transactions.executeWithoutResult(ignored -> {
            if (!steps.claimEvent()) return;
            for (int index = 0; index < observations.size(); index++) {
                var cause = new Cause(receiver, Optional.empty(), "inbox:" + id + ":" + index, event.receivedAt());
                var observed = new Observed(cause, Optional.of(id), observations.get(index));
                EventRouter.decide(observed, routing.facts(observed, principal, current.get(index)), late)
                        .forEach(route -> routing.apply(route, principal));
            }
        });
        return new Answer.Done();
    }
}
