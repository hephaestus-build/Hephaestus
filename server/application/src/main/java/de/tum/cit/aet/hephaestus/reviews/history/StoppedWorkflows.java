package de.tum.cit.aet.hephaestus.reviews.history;

import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceQueries;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.history.dto.ReviewHealthDTO.Code;
import de.tum.cit.aet.hephaestus.reviews.history.dto.ReviewHealthDTO.Problem;
import de.tum.cit.aet.hephaestus.reviews.history.dto.ReviewHealthDTO.Severity;
import de.tum.cit.aet.hephaestus.reviews.history.dto.ReviewHealthDTO.StoppedWorkflowsEvidenceDTO;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewModelBindings;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewGate;
import de.tum.cit.aet.hephaestus.reviews.workflows.WorkflowInUse;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** The settings, models and tools that can stop an active Workflow. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class StoppedWorkflows {
    /** A client reads a health report as one answer, so a problem names a few Workflows and counts all of them. */
    static final int NAMED = 20;

    private final WorkspaceQueries workspaces;
    private final ReviewGate gate;
    private final ItemDescriptorRegistry items;
    private final ReviewModelBindings models;

    List<Problem> problems(long workspaceId, List<WorkflowInUse> inUse) {
        var reviewed = new ArrayList<String>();
        var fromActivity = new ArrayList<String>();
        var onlyOnRequest = new ArrayList<String>();
        var unoffered = new ArrayList<String>();
        var uncapturable = new ArrayList<String>();
        for (var workflow : inUse) {
            reviewed.add(workflow.key());
            (workflow.events().isEmpty() ? onlyOnRequest : fromActivity).add(workflow.key());
            var offered = items.all().stream()
                    .filter(item -> workflow.supportsRoles(item, items.declared(item.kind())))
                    .toList();
            if (offered.isEmpty()) unoffered.add(workflow.key());
            else if (offered.stream().noneMatch(item -> workflow.canReview(item, items.declared(item.kind()))))
                uncapturable.add(workflow.key());
        }
        if (reviewed.isEmpty()) return List.of();

        var problems = new ArrayList<Problem>();
        var workspace = workspaces.findById(workspaceId).orElseThrow();
        boolean activity = gate.refusal(workspace, ReviewOrigin.EVENT).isEmpty();
        boolean request = gate.refusal(workspace, ReviewOrigin.REQUEST).isEmpty();
        if (!request) {
            var off = activity ? onlyOnRequest : reviewed;
            if (!off.isEmpty()) problems.add(problem(Code.REVIEWS_OFF, Severity.WARNING, off));
        } else if (!activity && !fromActivity.isEmpty()) {
            problems.add(problem(Code.AUTOMATIC_REVIEWS_OFF, Severity.WARNING, fromActivity));
        }
        // The model for work of nobody in particular: without it, no person's work has one either.
        var model = models.models(workspaceId, Collections.singletonList(null)).getFirst();
        if (model.model() == null) {
            var blocked = inUse.stream()
                    .filter(WorkflowInUse::needsModel)
                    .map(WorkflowInUse::key)
                    .toList();
            if (!blocked.isEmpty()) problems.add(problem(Code.NO_MODEL, Severity.CRITICAL, blocked));
        }
        if (!unoffered.isEmpty()) problems.add(problem(Code.UNOFFERED_CAPABILITIES, Severity.WARNING, unoffered));
        if (!uncapturable.isEmpty()) problems.add(problem(Code.UNCAPTURABLE_READS, Severity.WARNING, uncapturable));
        return problems;
    }

    private static Problem problem(Code code, Severity severity, List<String> workflowKeys) {
        return new Problem(
                code,
                severity,
                new StoppedWorkflowsEvidenceDTO(
                        workflowKeys.size(), workflowKeys.stream().limit(NAMED).toList()),
                "get_workflow_adoption");
    }
}
