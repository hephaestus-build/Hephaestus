package de.tum.cit.aet.hephaestus.agent.adapter;

import de.tum.cit.aet.hephaestus.agent.gateway.AgentProblems;
import de.tum.cit.aet.hephaestus.agent.gateway.AgentRunController;
import de.tum.cit.aet.hephaestus.agent.gateway.SandboxRoute;
import de.tum.cit.aet.hephaestus.agent.job.ReviewJobStateConflictException;
import de.tum.cit.aet.hephaestus.core.exception.ProblemType;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** The reviews' conflicts on the routes a sandbox calls, the only agent routes that reach a review job's state. */
@RestControllerAdvice(basePackageClasses = AgentRunController.class, annotations = SandboxRoute.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
public class ReviewControllerAdvice {

    @ExceptionHandler(ReviewJobStateConflictException.class)
    ProblemDetail handleAgentJobStateConflict(ReviewJobStateConflictException exception) {
        return AgentProblems.conflict(
                ProblemType.AGENT_JOB_STATE_CONFLICT, "Agent job state conflict", exception.getMessage());
    }
}
