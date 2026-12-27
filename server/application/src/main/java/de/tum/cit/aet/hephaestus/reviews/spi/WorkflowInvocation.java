package de.tum.cit.aet.hephaestus.reviews.spi;

import java.util.List;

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
}
