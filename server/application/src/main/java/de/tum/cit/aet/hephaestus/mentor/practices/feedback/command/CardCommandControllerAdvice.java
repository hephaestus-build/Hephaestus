package de.tum.cit.aet.hephaestus.mentor.practices.feedback.command;

import de.tum.cit.aet.hephaestus.core.exception.ProblemType;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.FeedbackCardController;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = FeedbackCardController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
class CardCommandControllerAdvice {
    /** The card refused the command, and nothing changed; the label names why. */
    @ExceptionHandler(CardCommandRejectedException.class)
    ProblemDetail handleRejected(CardCommandRejectedException exception) {
        return ProblemType.CARD_COMMAND_REJECTED.labelledProblem(
                HttpStatus.CONFLICT, "Card command conflict", exception.reason().label());
    }
}
