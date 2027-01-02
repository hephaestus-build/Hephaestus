package de.tum.cit.aet.hephaestus.reviews.triggers;

import de.tum.cit.aet.hephaestus.platform.telemetry.logging.LoggingUtils;
import de.tum.cit.aet.hephaestus.reviews.requests.InvalidReviewScopeException;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Answers review settings that cannot be saved. Reviews throws these refusals, so their answers live here too. */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class ReviewScopeControllerAdvice {

    @ExceptionHandler(InvalidReviewScopeException.class)
    ProblemDetail handleInvalidReviewScope(InvalidReviewScopeException exception) {
        return problem(HttpStatus.BAD_REQUEST, "We could not save the review scope", exception.getMessage());
    }

    private static ProblemDetail problem(HttpStatus status, String title, @Nullable String message) {
        ProblemDetail problem = ProblemDetail.forStatus(status);
        problem.setTitle(title);
        problem.setDetail(Optional.of(Objects.toString(message, "Request failed"))
                .map(LoggingUtils::sanitizeForLog)
                .filter(s -> !s.isBlank())
                .orElse("The practice request could not be processed."));
        return problem;
    }
}
