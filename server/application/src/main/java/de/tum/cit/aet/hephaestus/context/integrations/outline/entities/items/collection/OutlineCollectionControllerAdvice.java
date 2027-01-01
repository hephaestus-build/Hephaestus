package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.collection;

import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.MirrorRead;
import de.tum.cit.aet.hephaestus.platform.telemetry.logging.LoggingUtils;
import de.tum.cit.aet.hephaestus.platform.web.errors.DeferredUntilException;
import de.tum.cit.aet.hephaestus.platform.web.errors.ProblemType;
import java.time.Duration;
import java.time.Instant;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(
        basePackages = {
            "de.tum.cit.aet.hephaestus.context.integrations.outline.connections",
            "de.tum.cit.aet.hephaestus.context.integrations.outline.queries.people",
            "de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items"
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

    @ExceptionHandler(DeferredUntilException.class)
    ResponseEntity<ProblemDetail> handleRateLimited(DeferredUntilException exception) {
        ProblemDetail problem = ProblemType.OUTLINE_RATE_LIMITED.problem(
                HttpStatus.SERVICE_UNAVAILABLE,
                "Outline is limiting requests",
                "Outline is limiting how fast Hephaestus can send requests. Try again in a moment.");
        long seconds = Duration.between(Instant.now(), exception.until()).toSeconds();
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .header(HttpHeaders.RETRY_AFTER, Long.toString(Math.max(0, seconds) + 1))
                .body(problem);
    }

    @ExceptionHandler(MirrorRead.Failure.class)
    ProblemDetail handleApiFailure(MirrorRead.Failure exception) {
        return ProblemType.OUTLINE_UNREACHABLE.problem(
                HttpStatus.BAD_GATEWAY,
                "Hephaestus could not reach the Outline server",
                LoggingUtils.sanitizeForLog(exception.getMessage()));
    }
}
