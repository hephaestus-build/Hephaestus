package de.tum.cit.aet.hephaestus.connections.spi;

import de.tum.cit.aet.hephaestus.connections.event.ProviderEvent;
import de.tum.cit.aet.hephaestus.connections.event.UnprovenDeliveryException;
import org.jspecify.annotations.Nullable;

/**
 * Admission for messages the receiver published on an authenticated route. It runs after the delivery is durable, so
 * a failed lookup throws and the message is redelivered rather than dropped.
 */
public interface ProviderEventInterceptor {

    /** Whether messages on {@code subject} are admitted here. */
    boolean owns(String subject);

    /**
     * Runs {@code handling} with the route admitted for the workspace that {@code event} was stored for.
     *
     * @return {@code false} when the route may not be handled for that scope; the message is then acknowledged
     * @throws UnprovenDeliveryException when the event does not say which registration delivered it; the inbox holds it
     */
    boolean admit(@Nullable Long scopeId, ProviderEvent event, Runnable handling);
}
