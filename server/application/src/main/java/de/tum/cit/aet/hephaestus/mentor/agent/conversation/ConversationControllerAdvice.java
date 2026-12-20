package de.tum.cit.aet.hephaestus.mentor.agent.conversation;

import de.tum.cit.aet.hephaestus.agentruns.gateway.AgentProblems;
import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRoute;
import de.tum.cit.aet.hephaestus.core.exception.ProblemType;
import de.tum.cit.aet.hephaestus.mentor.agent.conversation.host.ConversationTurns;
import de.tum.cit.aet.hephaestus.mentor.agent.conversation.turn.exception.ConversationRefusedException;
import de.tum.cit.aet.hephaestus.mentor.agent.conversation.web.ConversationRoute;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationLeaseLostException;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationRejectedException;
import java.util.Locale;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** The conflicts of a conversation, on the developer's routes and on the routes a sandbox calls. */
@RestControllerAdvice(annotations = {ConversationRoute.class, SandboxRoute.class})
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

    /** A Hephaestus host wrote for a turn attempt that lost its lease. */
    @ExceptionHandler(ConversationLeaseLostException.class)
    ProblemDetail handleConversationLeaseLost(ConversationLeaseLostException exception) {
        return AgentProblems.conflict(ProblemType.CONVERSATION_LEASE_LOST, "Turn lease lost", exception.getMessage());
    }

    /** A turn attempt that must stop and end: the developer stopped it, or its deadline passed. */
    @ExceptionHandler(ConversationTurns.StopException.class)
    ProblemDetail handleTurnStop(ConversationTurns.StopException exception) {
        ProblemDetail problem =
                AgentProblems.conflict(ProblemType.CONVERSATION_TURN_STOPPED, "Turn stopped", exception.getMessage());
        problem.setProperty("stop", exception.reason().name().toLowerCase(Locale.ROOT));
        return problem;
    }
}
