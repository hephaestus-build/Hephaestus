package de.tum.cit.aet.hephaestus.context.commands.egress;

import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackDeliveryException;
import java.io.Serial;
import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "spi", propagate = false)
public class OutboundEgressSuppressedException extends FeedbackDeliveryException {

    @Serial
    private static final long serialVersionUID = 1L;

    public OutboundEgressSuppressedException(String operation) {
        super("The restore hold blocked the outbound operation: " + operation);
    }

    public OutboundEgressSuppressedException(String operation, Throwable cause) {
        super(
                "Hephaestus blocked the outbound operation because it could not read the restore hold state: "
                        + operation,
                cause);
    }
}
