package de.tum.cit.aet.hephaestus.mentor.checkin;

import de.tum.cit.aet.hephaestus.platform.errors.ProblemType;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(basePackageClasses = CheckInControllerAdvice.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
class CheckInControllerAdvice {
    /** The check-in's state refused the change; the label names why. */
    @ExceptionHandler(CheckInRejectedException.class)
    ProblemDetail handleRejected(CheckInRejectedException exception) {
        return ProblemType.CHECK_IN_REJECTED.labelledProblem(
                HttpStatus.CONFLICT, "Check-in conflict", exception.reason().label());
    }
}
