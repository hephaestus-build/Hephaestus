package de.tum.cit.aet.hephaestus.work.outline.collection;

import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineApiException;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineRateLimitedException;
import de.tum.cit.aet.hephaestus.platform.errors.ProblemType;
import de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils;
import java.time.Duration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Error mapper for the Outline admin controllers. Scoped to the Outline packages of
 * Connections and Work so every Outline REST route returns RFC-7807 {@code ProblemDetail} for its domain violations, following
 * the {@code docs/contributor/api-error-handling.mdx} convention (mirrors
 * {@code SlackChannelControllerAdvice}). Not-found / validation / auth flow through the global advice.
 *
 * <p>The live-proxy endpoints double as the connectivity probe, so the wire failures carry precise
 * semantics: Outline throttling → {@code 503} with a {@code Retry-After} hint; any other Outline API
 * failure → {@code 502} (the upstream, not this server, failed); a registration naming a collection
 * Outline does not know → {@code 422}. Each problem carries a stable machine-readable {@code type}
 * URI so clients can branch on the failure class instead of parsing titles.
 */
@RestControllerAdvice(
        basePackages = {
            "de.tum.cit.aet.hephaestus.connections.provider.outline",
            "de.tum.cit.aet.hephaestus.work.outline"
        })
@Order(Ordered.HIGHEST_PRECEDENCE)
public class OutlineCollectionControllerAdvice {

    @ExceptionHandler(UnknownOutlineCollectionException.class)
    ProblemDetail handleUnknownCollection(UnknownOutlineCollectionException exception) {
        return ProblemType.UNKNOWN_OUTLINE_COLLECTION.problem(
                HttpStatus.UNPROCESSABLE_CONTENT,
                "Collection not found in Outline",
                LoggingUtils.sanitizeForLog(exception.getMessage()));
    }

    @ExceptionHandler(OutlineRateLimitedException.class)
    ResponseEntity<ProblemDetail> handleRateLimited(OutlineRateLimitedException exception) {
        ProblemDetail problem = ProblemType.OUTLINE_RATE_LIMITED.problem(
                HttpStatus.SERVICE_UNAVAILABLE,
                "Outline is limiting requests",
                "Outline is limiting how fast Hephaestus can send requests. Try again in a moment.");
        ResponseEntity.BodyBuilder response = ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE);
        Duration retryAfter = exception.getRetryAfter();
        if (retryAfter != null) {
            response.header(HttpHeaders.RETRY_AFTER, Long.toString(Math.max(1, retryAfter.toSeconds())));
        }
        return response.body(problem);
    }

    @ExceptionHandler(OutlineApiException.class)
    ProblemDetail handleApiFailure(OutlineApiException exception) {
        return ProblemType.OUTLINE_UNREACHABLE.problem(
                HttpStatus.BAD_GATEWAY,
                "Hephaestus could not reach the Outline server",
                LoggingUtils.sanitizeForLog(exception.getMessage()));
    }
}
