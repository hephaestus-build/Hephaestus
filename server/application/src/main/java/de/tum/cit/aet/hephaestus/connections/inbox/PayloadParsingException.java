package de.tum.cit.aet.hephaestus.connections.inbox;

import java.io.Serial;
import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "inbox", propagate = false)
public class PayloadParsingException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    public PayloadParsingException(String message, Throwable cause) {
        super(message, cause);
    }

    public PayloadParsingException(String message) {
        super(message);
    }
}
