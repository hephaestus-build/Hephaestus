package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils;
import de.tum.cit.aet.hephaestus.workspaces.review.PracticeReviewPreconditionRequiredException;
import de.tum.cit.aet.hephaestus.workspaces.review.StalePracticeReviewSettingsException;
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

    @ExceptionHandler(StalePracticeReviewSettingsException.class)
    ProblemDetail handleStaleReviewSettings(StalePracticeReviewSettingsException exception) {
        return problem(HttpStatus.CONFLICT, "Practice review settings changed", exception.getMessage());
    }

    @ExceptionHandler(PracticeReviewPreconditionRequiredException.class)
    ProblemDetail handleReviewPreconditionRequired(PracticeReviewPreconditionRequiredException exception) {
        return problem(
                HttpStatus.PRECONDITION_REQUIRED, "Practice review settings version required", exception.getMessage());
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
