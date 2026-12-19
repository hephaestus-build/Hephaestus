package de.tum.cit.aet.hephaestus.mentor.agent.conversation;

import de.tum.cit.aet.hephaestus.agentruns.gateway.AgentConcurrentWriteAdvice;
import de.tum.cit.aet.hephaestus.agentruns.gateway.AgentProblems;
import de.tum.cit.aet.hephaestus.mentor.agent.conversation.web.ConversationRoute;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Answers a version conflict on the developer's conversation routes. {@link AgentConcurrentWriteAdvice} answers it on the
 * routes a sandbox calls, so one advice names the exception on each route.
 */
@RestControllerAdvice(annotations = ConversationRoute.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
public class ConversationConcurrentWriteAdvice {

    @ExceptionHandler(OptimisticLockingFailureException.class)
    ProblemDetail handleOptimisticLockingFailure() {
        return AgentProblems.concurrentModification();
    }
}
