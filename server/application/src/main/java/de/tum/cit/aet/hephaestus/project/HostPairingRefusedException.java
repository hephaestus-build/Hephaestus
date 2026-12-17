package de.tum.cit.aet.hephaestus.project;

import de.tum.cit.aet.hephaestus.core.exception.ProblemType;
import java.io.Serial;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;

/**
 * A refused read, approval, refusal or redemption of a host pairing request (ADR 0175). Each body is the same for every
 * cause it covers, so it does not tell a wrong pick or verifier from an unknown, expired or approved request.
 */
final class HostPairingRefusedException extends ErrorResponseException {
    @Serial
    private static final long serialVersionUID = 1L;

    private HostPairingRefusedException(HttpStatus status, ProblemType type, String title, String detail) {
        super(status, type.problem(status, title, detail), null);
    }

    static HostPairingRefusedException unavailable() {
        return new HostPairingRefusedException(
                HttpStatus.NOT_FOUND,
                ProblemType.PAIRING_UNAVAILABLE,
                "Pairing request unavailable",
                "This pairing request is not available. Start again in the editor.");
    }

    static HostPairingRefusedException pending() {
        return new HostPairingRefusedException(
                HttpStatus.CONFLICT,
                ProblemType.PAIRING_PENDING,
                "Pairing request pending",
                "Approve this pairing request in Hephaestus to connect the editor.");
    }

    /** Another tab signed in as another account after the page showed the request. Nothing changed. */
    static HostPairingRefusedException accountChanged() {
        return new HostPairingRefusedException(
                HttpStatus.CONFLICT,
                ProblemType.ACCOUNT_CHANGED,
                "Account changed",
                "You are signed in as another account than this page showed. Open the pairing page again.");
    }

    static HostPairingRefusedException accountNotActive() {
        return new HostPairingRefusedException(
                HttpStatus.UNAUTHORIZED,
                ProblemType.ACCOUNT_NOT_ACTIVE,
                "Account not active",
                "Your account is not active, so it cannot connect an editor.");
    }

    /** Another change of the account is in progress; the same request can pass in a moment. */
    static HostPairingRefusedException busy() {
        return new HostPairingRefusedException(
                HttpStatus.CONFLICT,
                ProblemType.CONCURRENT_MODIFICATION,
                "Concurrent modification",
                "Another change got in the way. Try again.");
    }

    static HostPairingRefusedException attemptLimit(long retryAfterSeconds) {
        var refused = new HostPairingRefusedException(
                HttpStatus.TOO_MANY_REQUESTS,
                ProblemType.ATTEMPT_LIMIT,
                "Too many wrong codes",
                "Too many wrong codes. Wait " + retryAfterSeconds + " seconds, then try again.");
        refused.getHeaders().set(HttpHeaders.RETRY_AFTER, Long.toString(retryAfterSeconds));
        return refused;
    }
}
