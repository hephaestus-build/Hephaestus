package de.tum.cit.aet.hephaestus.platform.errors;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;

/** A refusal that names its reason. Each response needs its own body for the request reference. */
public record RefusalProblem(ProblemType type, HttpStatus status, String detail, String reason) {

    /** A host must get the same answer wherever the request loses access to the team (ADR 0175). */
    public static final RefusalProblem UNKNOWN_TEAM = new RefusalProblem(
            ProblemType.UNKNOWN_TEAM, HttpStatus.NOT_FOUND, "This team project does not exist.", "UNAVAILABLE");

    /** The same for a host request that names a workspace and no team. */
    public static final RefusalProblem UNKNOWN_WORKSPACE = new RefusalProblem(
            ProblemType.UNKNOWN_WORKSPACE, HttpStatus.NOT_FOUND, "This workspace does not exist.", "UNAVAILABLE");

    public ProblemDetail create() {
        var problem = type.problem(status, status.getReasonPhrase(), detail);
        problem.setProperty("reason", reason);
        return problem;
    }
}
