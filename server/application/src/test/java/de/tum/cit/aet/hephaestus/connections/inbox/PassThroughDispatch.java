package de.tum.cit.aet.hephaestus.connections.inbox;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import java.util.function.BiConsumer;
import tools.jackson.databind.node.MissingNode;

/** Runs the handler without an inbox database and without the payload, for tests of the consumer. */
final class PassThroughDispatch {
    private PassThroughDispatch() {}

    static ProviderEventDispatch create() {
        var inbox = mock(ProviderEventDispatch.class);
        doAnswer(call -> {
                    ProviderEventHandler<Object> handler = call.getArgument(1);
                    BiConsumer<EventAttempt, Runnable> admission = call.getArgument(2);
                    var attempt = EventAttempt.none();
                    admission.accept(attempt, () -> handler.handle(MissingNode.getInstance(), attempt));
                    return false;
                })
                .when(inbox)
                .dispatch(any(), any(), any());
        return inbox;
    }
}
