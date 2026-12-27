package de.tum.cit.aet.hephaestus.agentruns.gateway;

import de.tum.cit.aet.hephaestus.agentruns.gateway.route.SandboxRoute;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Answers a version conflict on the routes a sandbox calls, whoever owns the route. */
@RestControllerAdvice(annotations = SandboxRoute.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
public class AgentConcurrentWriteAdvice {

    @ExceptionHandler(OptimisticLockingFailureException.class)
    ProblemDetail handleOptimisticLockingFailure() {
        return AgentProblems.concurrentModification();
    }
}
