package de.tum.cit.aet.hephaestus.reviews.spi;

import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.util.List;
import java.util.stream.Collectors;

/**
 * One run of a workflow package in an item review, and the practices that it checks. The review stores it when it is
 * planned, so each attempt runs the same practices together, also when some of them already have a result.
 *
 * @param workflowId the version of the package
 * @param practiceIds in ascending order, never empty
 */
public record WorkflowInvocation(long workflowId, List<Long> practiceIds) {
    public WorkflowInvocation {
        practiceIds = List.copyOf(practiceIds);
    }

    /** Names the run in each attempt of the review, also when some of its practices have ended. */
    public String identity() {
        return CanonicalDigest.sha256Hex(
                workflowId + ":" + practiceIds.stream().map(String::valueOf).collect(Collectors.joining(",")));
    }
}
