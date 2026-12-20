package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils;
import java.util.Objects;
import java.util.Optional;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Answers a review scope that cannot be saved. The review scope check throws it, so its answer lives here too. */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class ReviewScopeControllerAdvice {

    @ExceptionHandler(InvalidReviewScopeException.class)
    ProblemDetail handleInvalidReviewScope(InvalidReviewScopeException exception) {
        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.BAD_REQUEST);
        problem.setTitle("We could not save the review scope");
        problem.setDetail(Optional.of(Objects.toString(exception.getMessage(), "Request failed"))
                .map(LoggingUtils::sanitizeForLog)
                .filter(s -> !s.isBlank())
                .orElse("The practice request could not be processed."));
        return problem;
    }
}
