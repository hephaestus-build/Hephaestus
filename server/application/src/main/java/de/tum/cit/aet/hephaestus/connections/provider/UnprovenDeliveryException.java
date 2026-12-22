package de.tum.cit.aet.hephaestus.connections.provider;

import java.io.Serial;

/**
 * A stored event does not say which registration delivered it, so nothing proves that its connection still accepts it.
 * The inbox holds it as a dead letter. A replay repeats the same check and gives the event no proof.
 */
public class UnprovenDeliveryException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    public UnprovenDeliveryException() {
        super("The stored delivery names no registration");
    }
}
