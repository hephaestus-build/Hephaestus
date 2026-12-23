package de.tum.cit.aet.hephaestus.connections.provider.outline;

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

    public OutlineApiException(String message) {
        super(message);
    }

    public OutlineApiException(String message, @Nullable Throwable cause) {
        super(message, cause);
    }
}
