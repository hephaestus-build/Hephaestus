package de.tum.cit.aet.hephaestus.agentruns.gateway;

import de.tum.cit.aet.hephaestus.platform.errors.ProblemType;
import de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.modulith.NamedInterface;

/** The problems that each owner's controller advice answers the same way. */
@NamedInterface(name = "gateway", propagate = false)
public final class AgentProblems {
    private AgentProblems() {}

    /** A {@code 409} with the message of the owner's own domain exception, which is written for the reader. */
    public static ProblemDetail conflict(ProblemType type, String title, @Nullable String message) {
        return type.problem(
                HttpStatus.CONFLICT,
                title,
                Optional.ofNullable(message)
                        .map(LoggingUtils::sanitizeForLog)
                        .filter(s -> !s.isBlank())
                        .orElse("The server could not process this request."));
    }

    /**
     * An optimistic-lock failure that outlived its retries is a conflict, not a server fault: an admin screen and a
     * scheduler write the same rows, so the caller can repeat the request. Without this mapping,
     * {@code GlobalControllerAdvice} also answers {@code 409}, but without the type that the client reads.
     */
    public static ProblemDetail concurrentModification() {
        return conflict(
                ProblemType.CONCURRENT_MODIFICATION,
                "Concurrent modification",
                "The record changed while the server processed this request. Try again.");
    }
}
