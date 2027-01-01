package de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract;

import java.io.Serial;
import org.jspecify.annotations.Nullable;

/**
 * Raised when a call to the Outline API fails — an unreachable host, a rejected token, or an
 * unexpected response. Carries a human-readable reason suitable for surfacing to the admin who
 * is connecting the integration.
 */
public class OutlineApiException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    /** What our client found itself. A log can name it, because it has no text of Outline. */
    public enum Reason {
        NO_ADDRESS,
        ADDRESS_NOT_APPROVED,
        NO_TEAM_IN_THE_ANSWER,
    }

    private final @Nullable Reason reason;

    public OutlineApiException(String message) {
        this(message, (Throwable) null);
    }

    public OutlineApiException(String message, Reason reason) {
        super(message);
        this.reason = reason;
    }

    public OutlineApiException(String message, @Nullable Throwable cause) {
        super(message, cause);
        this.reason = null;
    }

    public @Nullable Reason reason() {
        return reason;
    }
}
