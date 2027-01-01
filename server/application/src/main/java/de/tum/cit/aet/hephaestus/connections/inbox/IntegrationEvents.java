package de.tum.cit.aet.hephaestus.connections.inbox;

import de.tum.cit.aet.hephaestus.connections.contract.Event;
import de.tum.cit.aet.hephaestus.connections.contract.EventHandler;
import de.tum.cit.aet.hephaestus.connections.contract.EventRouter;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.connections.contract.Events.Receiver;
import de.tum.cit.aet.hephaestus.connections.contract.Integration;
import de.tum.cit.aet.hephaestus.connections.contract.Observation;
import de.tum.cit.aet.hephaestus.connections.contract.Observation.Cause;
import de.tum.cit.aet.hephaestus.connections.contract.Observation.Observed;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import org.springframework.transaction.support.TransactionTemplate;

/** The verified inbox owns ordering, retries and the step receipt. A refused route rolls back its claim. */
public record IntegrationEvents<E>(
        String eventName,
        Integration<?, ?, E, ?> integration,
        Function<Event, E> decode,
        TransactionTemplate transactions,
        Routing routing)
        implements EventHandler {
    public interface Routing {
        EventRouter.Facts facts(Observed event);

        void apply(EventRouter.Route route);
    }

    @Override
    public String tool() {
        return integration.connect().provider();
    }

    @Override
    public Answer handle(Event event, EventSteps steps) {
        var receiver =
                new Receiver(Objects.requireNonNull(event.workspaceId()), Objects.requireNonNull(event.connectionId()));
        String id = Long.toString(ProviderEventDispatch.handledEvent().orElseThrow());
        var listen = integration.listen();
        List<Observation> observations = List.copyOf(listen.translate(decode.apply(event)));
        if (observations.stream().anyMatch(value -> !listen.reports().contains(value.kind())))
            throw new IllegalStateException("The integration reported an undeclared event");
        boolean late = steps.isTooLateToRespond();
        transactions.executeWithoutResult(ignored -> {
            if (!steps.claimEvent()) return;
            for (int index = 0; index < observations.size(); index++) {
                var cause = new Cause(receiver, Optional.empty(), "inbox:" + id + ":" + index, event.receivedAt());
                var observed = new Observed(cause, Optional.of(id), observations.get(index));
                EventRouter.decide(observed, routing.facts(observed)).stream()
                        .filter(route -> !late || route.effect() == EventRouter.Effect.NOTE)
                        .forEach(routing::apply);
            }
        });
        return new Answer.Done();
    }
}
