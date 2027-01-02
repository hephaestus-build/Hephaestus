package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.learning.contract.PracticeWorkflows;
import de.tum.cit.aet.hephaestus.learning.contract.ReadNeed;
import de.tum.cit.aet.hephaestus.learning.contract.WorkflowContentDTO;
import de.tum.cit.aet.hephaestus.learning.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.learning.spi.ReviewPracticeQueries.PracticeFacts;
import de.tum.cit.aet.hephaestus.learning.spi.ReviewPracticeQueries.PracticeVersionFacts;
import de.tum.cit.aet.hephaestus.learning.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceQueries.ReviewWorkspace;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRefusal;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.ReviewMethod;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Plans the trial of one version of a practice. Only trials still run a practice (ADR 0118). */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class TrialPlanner {
    private final ReviewPracticeQueries practices;
    private final PracticeWorkflows workflows;
    private final ProductItemQuery items;
    private final ReviewItemCoverage coverage;
    private final TrialGate gate;
    private final ReviewPlanner planner;
    private final JsonMapper json;

    /** @param people who holds the role that the practice is about */
    record Plan(
            PracticeFacts practice,
            PracticeVersionFacts version,
            boolean needsModel,
            List<Long> people,
            ReviewMethod method) {}

    static boolean needsModel(@Nullable WorkflowContentDTO workflow) {
        if (workflow == null) return true;
        var meta = workflow.meta();
        return meta != null && !meta.models().isEmpty();
    }

    Plan plan(ReviewRequest request, ReviewWorkspace workspace, ItemRef ref, ItemSnapshot pinned) {
        return plan(request, workspace, ref, pinned, false);
    }

    /** Source readiness comes from the saved manifest. Never read the current checks for a saved trial. */
    Plan savedTrial(ReviewRequest request, ReviewWorkspace workspace, ItemSnapshot pinned) {
        if (request.kind() != ReviewKind.TRIAL) throw new IllegalArgumentException("Only a trial can use a saved case");
        return plan(request, workspace, pinned.item(), pinned, true);
    }

    private Plan plan(
            ReviewRequest request, ReviewWorkspace workspace, ItemRef ref, ItemSnapshot pinned, boolean saved) {
        // Loaded by its id, as a draft practice is loaded nowhere else; the trial tries the version it names. A
        // practice deleted since the trial named it answers as a practice that never existed.
        long practiceId = request.practiceIds().getFirst();
        var practice = practices
                .forTrial(request.workspaceId(), practiceId)
                .orElseThrow(() -> new EntityNotFoundException("Practice", practiceId));
        var version = version(request, practice);
        gate.require(workspace, pinned, practice, version);
        var definition = json.convertValue(version.definition(), PracticeDefinition.class);
        var covered = coverage.of(workspace, pinned);
        var requester = Objects.requireNonNull(request.requestedById());
        if (covered.refusedFor(definition.about()).contains(requester))
            throw planner.ownAiChoiceRefusal(request.workspaceId(), requester);
        var holders = covered.holders(definition.about());
        var reason = holders.reason();
        if (reason == null && !saved) reason = readiness(definition, pinned, ref.kind());
        ReviewPlanner.refuseWorkThatNobodyReviews(Collections.singleton(reason));
        // A trial with nothing to try would end at once; it is refused instead, with the reason it could not run.
        if (reason != null) {
            var refusal =
                    new ReviewRequestRejected(ReviewRequestRejected.Reason.ITEM_INELIGIBLE, ReviewRefusal.CANNOT_TRY);
            refusal.getBody().setProperty("withheldReason", reason);
            throw refusal;
        }
        boolean needsModel = needsModel(workflows
                .forVersions(request.workspaceId(), Set.of(version.id()))
                .get(version.id()));
        var people = new ArrayList<@Nullable Long>(holders.accounts());
        if (people.isEmpty()) people.add(null);
        var models = planner.models(request.workspaceId(), ReviewPlanner.ownWordsOf(request, ref.kind()), people);
        if (needsModel && models.getFirst().model() == null) throw ReviewRequestRejected.modelUnavailable();
        return new Plan(practice, version, needsModel, holders.accounts(), planner.method(needsModel, models));
    }

    /**
     * The version that the trial names, or the current one. A version of another practice or another workspace answers
     * as a practice that does not exist, so the answer tells nothing of where the version is.
     */
    private PracticeVersionFacts version(ReviewRequest request, PracticeFacts practice) {
        var named = request.practiceVersionId();
        if (named == null) return practice.current();
        var pin = PracticeVersionFacts.pinned(
                practices.versions(request.workspaceId(), Set.of(named)), practice.id(), named);
        if (pin == null) throw new EntityNotFoundException("Practice", named);
        return pin;
    }

    /** An optional read of the checks never waits: the practice judges without them, as it would with none. */
    private @Nullable String readiness(PracticeDefinition definition, ItemSnapshot pinned, ItemKind kind) {
        var checks = items.checks(kind).orElse(null);
        if (checks == null
                || definition.reads().sources().stream()
                        .noneMatch(read -> read.source().equals(checks.source()) && read.need() != ReadNeed.OPTIONAL))
            return null;
        return switch (checks.checks(pinned, null)) {
            case SETTLED -> null;
            case PENDING -> ReviewWithholdings.CHECKS_PENDING;
            case AWAITING_APPROVAL -> ReviewWithholdings.CHECKS_AWAITING_APPROVAL;
            case NONE_REPORTED -> ReviewWithholdings.NO_CHECKS_REPORTED;
        };
    }
}
