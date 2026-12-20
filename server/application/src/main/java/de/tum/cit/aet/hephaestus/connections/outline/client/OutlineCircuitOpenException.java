package de.tum.cit.aet.hephaestus.connections.outline.client;

import de.tum.cit.aet.hephaestus.platform.errors.TransientFailure;
import java.io.Serial;

/**
 * The circuit breaker refused the call because recent calls to Outline failed. An immediate retry meets the same open
 * breaker, so it is not {@linkplain #isRetryable() retryable} in place; the same work can succeed later.
 */
public final class OutlineCircuitOpenException extends OutlineApiException implements TransientFailure {

    @Serial
    private static final long serialVersionUID = 1L;

    OutlineCircuitOpenException(Throwable cause) {
        super("Outline API is temporarily unavailable (circuit open)", cause);
    }
}
