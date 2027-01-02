package de.tum.cit.aet.hephaestus.learning.entry;

import de.tum.cit.aet.hephaestus.platform.web.ClosedInput;
import de.tum.cit.aet.hephaestus.platform.web.errors.ProblemType;
import java.util.Objects;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(basePackages = "de.tum.cit.aet.hephaestus.learning")
@Order(Ordered.HIGHEST_PRECEDENCE)
class LearningControllerAdvice {

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ProblemDetail handleUnreadableRequest(HttpMessageNotReadableException exception) {
        if (exception.getMostSpecificCause() instanceof ClosedInput.UnknownField unknown)
            return problem("Invalid request", Objects.requireNonNullElse(unknown.getMessage(), "Unknown key"));
        return problem("Bad Request", "Failed to read request");
    }

    @ExceptionHandler(StaleDraftException.class)
    ProblemDetail handleStaleDraft(StaleDraftException exception) {
        var detail =
                ProblemType.CHANGED_SINCE_SHOWN.problem(HttpStatus.CONFLICT, "Draft changed", exception.getMessage());
        detail.setProperty("reason", exception.reason());
        detail.setProperty("updatedBy", exception.updatedBy());
        detail.setProperty("updatedAt", exception.updatedAt());
        return detail;
    }

    private static ProblemDetail problem(String title, String detail) {
        var problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, detail);
        problem.setTitle(title);
        return problem;
    }
}
