package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.learning.contract.PracticeWorkflows;
import de.tum.cit.aet.hephaestus.learning.spi.ReviewPracticeQueries.PracticeFacts;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceQueries;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.requests.spi.ReviewModelBindings;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ReviewHealthDTO.Code;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ReviewHealthDTO.Problem;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ReviewHealthDTO.Severity;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ReviewHealthDTO.StoppedPracticesEvidenceDTO;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * What stops the reviews of the practices that Hephaestus reviews, by the rules that stop them: {@link ReviewGate}'s
 * for the workspace and for a practice's definition, and the review model that {@link TrialPlanner} asks for. A
 * practice that people or nobody review is not stopped: an admin chose that.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class StoppedPractices {
    /** A client reads a health report as one answer, so a problem names a few practices and counts all of them. */
    static final int NAMED = 20;

    private final WorkspaceQueries workspaces;
    private final ReviewGate gate;
    private final TrialGate practices;
    private final ItemDescriptorRegistry items;
    private final ReviewModelBindings models;
    private final PracticeWorkflows workflows;

    List<Problem> problems(long workspaceId, List<PracticeFacts> inUse) {
        var reviewed = new ArrayList<String>();
        var fromActivity = new ArrayList<String>();
        var onlyOnRequest = new ArrayList<String>();
        var unoffered = new ArrayList<String>();
        var uncapturable = new ArrayList<String>();
        for (var practice : inUse) {
            var refusal = refusal(practice).orElse(null);
            if (refusal == TrialRefusal.NOT_REVIEWED_BY_HEPHAESTUS) continue;
            reviewed.add(practice.slug());
            (practices.startsFromActivity(practice) ? fromActivity : onlyOnRequest).add(practice.slug());
            if (refusal == TrialRefusal.UNOFFERED_CAPABILITIES) unoffered.add(practice.slug());
            if (refusal == TrialRefusal.UNCAPTURABLE_READS) uncapturable.add(practice.slug());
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
            var packages = workflows.forVersions(
                    workspaceId, inUse.stream().map(p -> p.current().id()).collect(Collectors.toSet()));
            var blocked = inUse.stream()
                    .filter(p -> reviewed.contains(p.slug()))
                    .filter(p ->
                            TrialPlanner.needsModel(packages.get(p.current().id())))
                    .map(PracticeFacts::slug)
                    .toList();
            if (!blocked.isEmpty()) problems.add(problem(Code.NO_MODEL, Severity.CRITICAL, blocked));
        }
        if (!unoffered.isEmpty()) problems.add(problem(Code.UNOFFERED_CAPABILITIES, Severity.WARNING, unoffered));
        if (!uncapturable.isEmpty()) problems.add(problem(Code.UNCAPTURABLE_READS, Severity.WARNING, uncapturable));
        return problems;
    }

    private Optional<TrialRefusal> refusal(PracticeFacts practice) {
        var descriptors = practice.kind().descriptors(items.all());
        if (descriptors.isEmpty()) return practices.refusal(practice, null);
        // A submission is an independent way to request a review. Connected providers share the event rules.
        var connected = descriptors.stream()
                .filter(item -> !item.kind().isCapturedWork())
                .toList();
        if (!connected.isEmpty()
                && descriptors.stream()
                        .filter(item -> item.kind().isCapturedWork())
                        .anyMatch(item -> practices.refusal(practice, item).isEmpty())) return Optional.empty();
        return (connected.isEmpty() ? descriptors : connected)
                .stream()
                        .map(item -> practices.refusal(practice, item))
                        .flatMap(Optional::stream)
                        .findFirst();
    }

    private static Problem problem(Code code, Severity severity, List<String> slugs) {
        return new Problem(
                code,
                severity,
                new StoppedPracticesEvidenceDTO(
                        slugs.size(), slugs.stream().limit(NAMED).toList()),
                "list_practices");
    }
}
