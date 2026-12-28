package de.tum.cit.aet.hephaestus.connections.inbox;

import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * Admission for messages the receiver published on an authenticated route. It runs after the delivery is durable, so
 * a failed lookup throws and the message is redelivered rather than dropped.
 */
@NamedInterface(name = "spi", propagate = false)
public interface ProviderEventInterceptor {

    /** Whether messages on {@code subject} are admitted here. */
    boolean owns(String subject);

    /**
     * Runs {@code handling} with the route admitted for the workspace that the event was stored for.
     *
     * @return {@code false} when the route may not be handled for that scope; the message is then acknowledged
     * @throws UnprovenDeliveryException when the event does not say which registration delivered it; the inbox holds it
     */
    boolean admit(@Nullable Long scopeId, ProviderEvent event, EventSteps attempt, Runnable handling);
}
