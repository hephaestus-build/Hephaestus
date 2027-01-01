package de.tum.cit.aet.hephaestus.mentoring.conversations;

import de.tum.cit.aet.hephaestus.mentoring.conversations.turn.exception.ConversationRefusedException;
import de.tum.cit.aet.hephaestus.mentoring.conversations.web.ConversationRoute;
import de.tum.cit.aet.hephaestus.platform.web.errors.ProblemType;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** The conflicts of a conversation, on the developer's routes. */
@RestControllerAdvice(annotations = ConversationRoute.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
public class ConversationControllerAdvice {

    /** Hephaestus declines the member; the detail names the setting that changes it. */
    @ExceptionHandler(ConversationRefusedException.class)
    ProblemDetail handleConversationRefused(ConversationRefusedException exception) {
        return ProblemType.CONVERSATION_REFUSED.labelledProblem(
                HttpStatus.CONFLICT,
                "Hephaestus cannot reply",
                exception.reason().label());
    }

    /** The ledger refused a write that conflicts with its state; the detail is worded for the developer. */
    @ExceptionHandler(ConversationRejectedException.class)
    ProblemDetail handleConversationRejected(ConversationRejectedException exception) {
        return ProblemType.CONVERSATION_REJECTED.labelledProblem(
                HttpStatus.CONFLICT, "Conversation conflict", exception.reason().label());
    }
}
