package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.practices.contract.PinnedWorkflow;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries.PracticeVersionFacts;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReads;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPlanner.SelectedPractice;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/**
 * One run of a workflow package in an item review, and the practices that it checks. The review stores it when it is
 * planned, so each attempt runs the same practices together, also when some of them already have a result.
 *
 * @param workflowId the version of the package
 * @param practiceIds in ascending order, never empty
 */
record WorkflowInvocation(long workflowId, List<Long> practiceIds) {
    WorkflowInvocation {
        practiceIds = List.copyOf(practiceIds);
    }

    /** What the practices of one run share, so that one read of the work is right for each of them. */
    private record Shared(
            long workflowId,
            @Nullable AboutRole about,
            @Nullable Long developerId,
            PracticeReads reads) {}

    /**
     * The runs of a plan. A withheld practice is in none, and neither is one whose version names no package.
     *
     * @param workflows the package of each practice version that names one
     */
    static List<WorkflowInvocation> of(
            Collection<SelectedPractice> planned,
            Map<Long, PinnedWorkflow> workflows,
            Function<PracticeVersionFacts, PracticeDefinition> definitionOf) {
        var together = new LinkedHashMap<Shared, List<Long>>();
        var invocations = new ArrayList<WorkflowInvocation>();
        planned.stream()
                .filter(selected -> selected.reason() == null)
                .sorted(Comparator.comparingLong(selected -> selected.practice().id()))
                .forEach(selected -> {
                    var pinned = workflows.get(selected.version().id());
                    if (pinned == null) return;
                    long practiceId = selected.practice().id();
                    var workflow = pinned.workflow();
                    if (!workflow.runsTogether()) {
                        invocations.add(new WorkflowInvocation(workflow.id(), List.of(practiceId)));
                        return;
                    }
                    var definition = definitionOf.apply(selected.version());
                    var roles = selected.roles();
                    var shared = new Shared(
                            workflow.id(),
                            definition.about(),
                            roles.isEmpty() ? null : roles.getFirst(),
                            definition.reads());
                    together.computeIfAbsent(shared, ignored -> new ArrayList<>())
                            .add(practiceId);
                });
        together.forEach(
                (shared, practiceIds) -> invocations.add(new WorkflowInvocation(shared.workflowId(), practiceIds)));
        invocations.sort(Comparator.comparingLong(run -> run.practiceIds().getFirst()));
        return List.copyOf(invocations);
    }
}
