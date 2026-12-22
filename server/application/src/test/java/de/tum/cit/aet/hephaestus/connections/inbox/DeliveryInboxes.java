package de.tum.cit.aet.hephaestus.connections.inbox;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

/** Consumer lifecycle tests run callbacks without an inbox database. */
final class DeliveryInboxes {
    private DeliveryInboxes() {}

    static ProviderEventDispatch passthrough() {
        var inbox = mock(ProviderEventDispatch.class);
        doAnswer(call -> {
                    call.<Runnable>getArgument(1).run();
                    return false;
                })
                .when(inbox)
                .dispatch(any(), any());
        return inbox;
    }
}
