package de.tum.cit.aet.hephaestus.connections.inbox;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.connections.contract.Event;
import de.tum.cit.aet.hephaestus.connections.contract.EventHandler;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import java.util.function.BiConsumer;

/** Runs the handler without an inbox database and without the payload, for tests of the consumer. */
final class PassThroughDispatch {
    private PassThroughDispatch() {}

    static ProviderEventDispatch create() {
        var inbox = mock(ProviderEventDispatch.class);
        doAnswer(call -> {
                    EventHandler handler = call.getArgument(1);
                    BiConsumer<EventSteps, Runnable> admission = call.getArgument(2);
                    ProviderEventStore.Claimed claimed = call.getArgument(0);
                    var attempt = EventSteps.untracked();
                    admission.accept(
                            attempt,
                            () -> handler.handle(
                                    new Event(
                                            handler.tool(),
                                            handler.eventName(),
                                            claimed.workspaceId(),
                                            claimed.event().receivedAt(),
                                            ""),
                                    attempt));
                    return false;
                })
                .when(inbox)
                .dispatch(any(), any(), any());
        return inbox;
    }
}
