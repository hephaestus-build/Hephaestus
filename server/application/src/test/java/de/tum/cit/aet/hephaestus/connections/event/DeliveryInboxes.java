package de.tum.cit.aet.hephaestus.connections.event;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventDispatch;

/** Consumer lifecycle tests run callbacks without an inbox database. */
public final class DeliveryInboxes {
    private DeliveryInboxes() {}

    public static ProviderEventDispatch passthrough() {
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
