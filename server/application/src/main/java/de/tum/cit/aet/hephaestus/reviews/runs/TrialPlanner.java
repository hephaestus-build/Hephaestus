package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.learning.LearningEntries;
import de.tum.cit.aet.hephaestus.learning.LearningState;
import de.tum.cit.aet.hephaestus.learning.LearningType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceQueries.ReviewWorkspace;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRefusal;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestRejected;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.PinnedPractice.Questions;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.ReviewMethod;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Plans the trial of one version of a practice. Only trials still run a practice (ADR 0118). */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class TrialPlanner {
    private final LearningEntries learning;
    private final ProductItemQuery items;
    private final ReviewItemCoverage coverage;
    private final TrialGate gate;
    private final ReviewPlanner planner;

    /** @param people who holds the role that the practice is about */
    record Plan(
            LearningEntries.Version version,
            Questions questions,
            boolean needsModel,
            List<Long> people,
            ReviewMethod method) {}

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
        gate.require(workspace, pinned);
        var version = version(request);
        var workflow = request.testWorkflow();
        var selected = gate.select(
                workspace.id(),
                ref.kind(),
                version.id(),
                workflow == null ? null : workflow.versionId(),
                workflow == null ? null : workflow.key());
        var definition = selected.questions();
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
        boolean needsModel = selected.needsModel();
        var people = new ArrayList<@Nullable Long>(holders.accounts());
        if (people.isEmpty()) people.add(null);
        var models = planner.models(request.workspaceId(), ReviewPlanner.ownWordsOf(request, ref.kind()), people);
        if (needsModel && models.getFirst().model() == null) throw ReviewRequestRejected.modelUnavailable();
        return new Plan(version, definition, needsModel, holders.accounts(), planner.method(needsModel, models));
    }

    /**
     * The version that the trial names, or the current one. A version of another practice or another workspace answers
     * as a practice that does not exist, so the answer tells nothing of where the version is.
     */
    private LearningEntries.Version version(ReviewRequest request) {
        long workspaceId = request.workspaceId();
        long practiceId = request.practiceIds().getFirst();
        var entry = learning.withIds(workspaceId, Set.of(practiceId)).stream()
                .filter(row -> row.id() == practiceId
                        && row.type() == LearningType.PRACTICE
                        && row.state() == LearningState.ACTIVE)
                .findFirst()
                .orElseThrow(() -> new EntityNotFoundException("Practice", practiceId));
        long named = request.practiceVersionId() == null ? entry.versionId() : request.practiceVersionId();
        var version = learning.versions(workspaceId, Set.of(named)).get(named);
        if (version == null || version.entryId() != practiceId || version.type() != LearningType.PRACTICE)
            throw new EntityNotFoundException("Practice", practiceId);
        return version;
    }

    /** An optional read of the checks never waits: the practice judges without them, as it would with none. */
    private @Nullable String readiness(Questions definition, ItemSnapshot pinned, ItemKind kind) {
        var checks = items.checks(kind).orElse(null);
        if (checks == null
                || definition.reads().stream()
                        .noneMatch(read -> read.source().equals(checks.source()) && read.required())) return null;
        return switch (checks.checks(pinned, null)) {
            case SETTLED -> null;
            case PENDING -> ReviewWithholdings.CHECKS_PENDING;
            case AWAITING_APPROVAL -> ReviewWithholdings.CHECKS_AWAITING_APPROVAL;
            case NONE_REPORTED -> ReviewWithholdings.NO_CHECKS_REPORTED;
        };
    }
}
