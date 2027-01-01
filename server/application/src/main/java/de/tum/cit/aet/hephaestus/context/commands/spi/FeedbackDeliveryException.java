package de.tum.cit.aet.hephaestus.context.commands.spi;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.platform.web.errors.TransientFailures;
import java.io.Serial;

/** A delivery failure. Only the writer knows whether a provider write may already have started. */
public class FeedbackDeliveryException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    private final CopyNotSentReason reason;

    public FeedbackDeliveryException(String message) {
        this(CopyNotSentReason.PREPARATION_FAILED, message);
    }

    public FeedbackDeliveryException(CopyNotSentReason reason, String message) {
        super(message);
        this.reason = reason;
    }

    public FeedbackDeliveryException(String message, Throwable cause) {
        this(CopyNotSentReason.PREPARATION_FAILED, message, cause);
    }

    public FeedbackDeliveryException(CopyNotSentReason reason, String message, Throwable cause) {
        super(message, cause);
        this.reason = reason;
    }

    /**
     * Why {@code failure} ends the copies. Use only before the write fence. Provider messages can contain private text.
     * A short outage of our own database says nothing about the copies, so it is thrown on, and the send tries again.
     */
    public static CopyNotSentReason beforeWrite(RuntimeException failure) {
        if (TransientFailures.isTransientDatabase(failure)) throw failure;
        if (ProviderReply.causeOf(failure, ProviderReply.ThrottleException.class) != null)
            return CopyNotSentReason.RATE_LIMITED;
        if (failure instanceof FeedbackNotSentException
                || ProviderReply.causeOf(failure, ConnectionEndedException.class) != null)
            return CopyNotSentReason.TARGET_UNAVAILABLE;
        return failure instanceof FeedbackDeliveryException delivery
                ? delivery.reason
                : CopyNotSentReason.PREPARATION_FAILED;
    }
}
