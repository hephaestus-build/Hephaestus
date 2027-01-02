package de.tum.cit.aet.hephaestus.reviews.evidence.admission;

import java.io.Serial;
import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "admission", propagate = false)
public class JobDeliveryException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    public JobDeliveryException(String message) {
        super(message);
    }

    public JobDeliveryException(String message, Throwable cause) {
        super(message, cause);
    }
}
