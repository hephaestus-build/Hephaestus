package de.tum.cit.aet.hephaestus.connections.provider;

import de.tum.cit.aet.hephaestus.connections.provider.dispatch.DeliveryScope;
import java.time.Instant;

/** The steps of the delivery on this thread. An ordinary sync has no stored delivery and runs every step. */
public interface DeliveryInbox {

    static DeliveryInbox current() {
        return DeliveryScope.current();
    }

    /** Claims a step in the same transaction as its writes. False if a previous attempt committed it. */
    boolean claim(String step);

    /** A handler can skip a provider call when the step that needed it already committed. */
    boolean completed(String step);

    boolean isDispatching();

    /** Retries and replays keep the original receipt time. */
    Instant receivedAtOr(Instant fallback);

    /** Whether another counted failure would leave the delivery for replay. */
    boolean isLastCountedAttempt();
}
