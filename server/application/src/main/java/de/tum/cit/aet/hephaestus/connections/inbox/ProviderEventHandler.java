package de.tum.cit.aet.hephaestus.connections.inbox;

import org.springframework.modulith.NamedInterface;

/**
 * Handles the stored events of one {@link EventTypeKey}. The inbox reads the payload and calls the handler on the thread
 * that claimed the event. It handles the events of one workspace and subject one after the other, and different ones at
 * the same time.
 *
 * <p>What a handler throws decides about the event: the inbox tries it again or keeps it for a replay. So a handler does
 * not swallow a failure.
 *
 * @param <T> the type of the payload
 */
@NamedInterface(name = "spi", propagate = false)
public interface ProviderEventHandler<T> {
    /** One key has at most one handler. */
    EventTypeKey key();

    Class<T> payloadType();

    /**
     * Runs without a transaction, so a handler can ask the provider first. The writes stand in
     * {@link EventAttempt#once}, or in own transactions that each claim a step.
     */
    void handle(T payload, EventAttempt attempt);

    /** False while the feature of the handler is off. An accepted event then waits in the inbox. */
    default boolean isEnabled() {
        return true;
    }
}
