package de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items;

import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.DeferredUntilException;
import java.time.Clock;
import java.time.Duration;
import lombok.RequiredArgsConstructor;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@ConditionalOnServerRole
@RestControllerAdvice(
        basePackages = {
            "de.tum.cit.aet.hephaestus.context.integrations.figma.connections",
            "de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items"
        })
@Order(Ordered.HIGHEST_PRECEDENCE)
@RequiredArgsConstructor
class FigmaControllerAdvice {
    private final Clock clock;

    @ExceptionHandler(SecurityException.class)
    ProblemDetail accessChanged() {
        return ProblemDetail.forStatusAndDetail(
                HttpStatus.FORBIDDEN, "Figma access changed. Check the connection and try again.");
    }

    @ExceptionHandler(FigmaApi.Failure.class)
    ProblemDetail unavailable(FigmaApi.Failure failure) {
        return switch (failure.reason()) {
            case MISSING, REFUSED ->
                ProblemDetail.forStatusAndDetail(
                        HttpStatus.UNPROCESSABLE_CONTENT,
                        "Check the link and the Figma account that you used. This account could not open the selection.");
            case TOO_LARGE ->
                ProblemDetail.forStatusAndDetail(
                        HttpStatus.UNPROCESSABLE_CONTENT,
                        "This selection is too large to open here. Choose a smaller file.");
            case UNAVAILABLE ->
                ProblemDetail.forStatusAndDetail(
                        HttpStatus.BAD_GATEWAY, "Figma did not return the requested details. Try again later.");
        };
    }

    @ExceptionHandler(DeferredUntilException.class)
    ResponseEntity<ProblemDetail> rateLimit(DeferredUntilException limit) {
        long seconds =
                Math.max(1, Duration.between(clock.instant(), limit.until()).toSeconds() + 1);
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .header(HttpHeaders.RETRY_AFTER, Long.toString(seconds))
                .body(ProblemDetail.forStatusAndDetail(
                        HttpStatus.SERVICE_UNAVAILABLE, "Figma is limiting requests. Try again later."));
    }
}
