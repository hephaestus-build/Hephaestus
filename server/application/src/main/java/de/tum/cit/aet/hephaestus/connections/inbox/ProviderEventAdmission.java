package de.tum.cit.aet.hephaestus.connections.inbox;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import java.time.Duration;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * Decides about each verified event of a provider in the transaction that receives it. The inbox writes the row without
 * its content, asks, and then does what the answer says. An admission never writes to the inbox.
 *
 * @param <T> the content as the inbox reads it
 */
@NamedInterface(name = "spi", propagate = false)
public interface ProviderEventAdmission<T> {
    IntegrationKind kind();

    /**
     * The one event that this admission handles without the queue. Empty for an admission that decides about each other
     * event of the provider. Such an event still needs a handler of the queue, or the receiver drops it unread.
     */
    default Optional<EventTypeKey> onlyEvent() {
        return Optional.empty();
    }

    Class<T> payloadType();

    /** How long each statement of the transaction waits for a lock before the event fails. */
    Duration lockWait();

    /**
     * All work joins the transaction of the receiver, which holds the connection locked. An exception stores nothing, and
     * the provider gets an error.
     */
    Answer receive(T payload, EventArrival event);

    @NamedInterface(name = "spi", propagate = false)
    sealed interface Answer {
        /** No row stays, so nothing says that the provider sent this event. */
        @NamedInterface(name = "spi", propagate = false)
        record StoreNothing() implements Answer {}

        /**
         * The work is done, and the queue never sees the event.
         *
         * @param resource the message that the admission identified, or null to keep the resources of the delivery
         * @param keepsContent whether the row keeps the content too
         */
        @NamedInterface(name = "spi", propagate = false)
        record Handled(
                @Nullable String producer,
                @Nullable String resource,
                @Nullable String author,
                boolean keepsContent) implements Answer {}

        /**
         * The queue gives the event to the handler of its subject.
         *
         * @param reduced what the row holds in place of the content, or {@code null} for the content as it came
         */
        @NamedInterface(name = "spi", propagate = false)
        record Later(@Nullable Object reduced) implements Answer {}
    }
}
