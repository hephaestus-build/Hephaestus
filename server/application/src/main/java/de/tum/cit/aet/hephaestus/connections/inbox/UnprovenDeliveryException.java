package de.tum.cit.aet.hephaestus.connections.inbox;

import java.io.Serial;
import org.springframework.modulith.NamedInterface;

/**
 * A stored event does not say which registration delivered it, so nothing proves that its connection still accepts it.
 * The inbox holds it as a failed event. A replay repeats the same check and gives the event no proof.
 */
@NamedInterface(name = "inbox", propagate = false)
public class UnprovenDeliveryException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    public UnprovenDeliveryException() {
        super("The stored delivery names no registration");
    }
}
