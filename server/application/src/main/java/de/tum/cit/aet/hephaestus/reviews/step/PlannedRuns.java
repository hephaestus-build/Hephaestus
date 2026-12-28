package de.tum.cit.aet.hephaestus.reviews.step;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.PinnedWorkflow;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeWorkflows;
import de.tum.cit.aet.hephaestus.reviews.spi.PinnedPractice;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.WorkflowInvocation;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewSteps.Begin;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * The steps that the stored runs of a review can have. The name of a step is stored in clear and longer than the
 * contents, so it comes from the manifest of the package, never from what a program read. A review without a package has
 * no steps.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class PlannedRuns {
    private final ReviewSnapshotQuery reviews;
    private final PracticeWorkflows workflows;

    /** Only the outermost workflow stands for the run itself. Each child has a declared name and kind. */
    boolean have(long workspaceId, UUID reviewId, Begin step) {
        var review = reviews.find(workspaceId, reviewId).orElse(null);
        if (review == null || review.invocations().isEmpty()) return false;
        var versions = review.practices().stream()
                .collect(Collectors.toMap(PinnedPractice::practiceId, PinnedPractice::practiceVersionId));
        var pinned = workflows.pinned(workspaceId, Set.copyOf(versions.values()));
        for (var run : review.invocations()) {
            var version = versions.get(run.practiceIds().getFirst());
            var named = version == null ? null : pinned.get(version);
            if (named != null && named.workflow().id() == run.workflowId() && isOf(run, named.workflow(), step))
                return true;
        }
        return false;
    }

    private static boolean isOf(WorkflowInvocation run, PinnedWorkflow.Workflow workflow, Begin step) {
        var path = step.path();
        if (!path.root().equals(ReviewStepPath.root(workflow.key(), run.identity()))
                || !step.workflowDigest().equals(workflow.digest())) return false;
        if (path.parent() == null) return step.kind() == ReviewStepKind.WORKFLOW;
        var listed = workflow.steps().stream()
                .collect(Collectors.toMap(PinnedWorkflow.Step::name, PinnedWorkflow.Step::kind));
        var names = path.names();
        for (int i = 1; i < names.size() - 1; i++) {
            if (!ReviewStepKind.WORKFLOW.name().equals(listed.get(names.get(i)))) return false;
        }
        return step.kind().name().equals(listed.get(path.name()));
    }
}
