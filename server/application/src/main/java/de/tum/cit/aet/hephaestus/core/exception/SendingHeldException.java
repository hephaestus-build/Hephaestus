package de.tum.cit.aet.hephaestus.core.exception;

import java.io.Serial;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * A request that must send at once arrived while the restore barrier holds every send ({@code core.action.RestoreBarrier}).
 * The caller did nothing wrong and can send the same request again when the check after the restore ends.
 */
public final class SendingHeldException extends ErrorResponseException {
    @Serial
    private static final long serialVersionUID = 1L;

    /** A check usually ends within minutes, and can wait an hour for a provider. */
    static final String RETRY_AFTER_SECONDS = "300";

    public SendingHeldException() {
        super(
                HttpStatus.SERVICE_UNAVAILABLE,
                ProblemDetail.forStatusAndDetail(
                        HttpStatus.SERVICE_UNAVAILABLE,
                        "Hephaestus is checking its sends after a restore. Nothing was sent. Try again later."),
                null);
        getBody().setTitle("Hephaestus is checking its sends");
        getHeaders().set(HttpHeaders.RETRY_AFTER, RETRY_AFTER_SECONDS);
    }
}
