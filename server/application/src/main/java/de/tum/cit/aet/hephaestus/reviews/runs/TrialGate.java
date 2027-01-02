package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceQueries.ReviewWorkspace;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestRejected;
import de.tum.cit.aet.hephaestus.reviews.review.TrialRefusal;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.workflows.Criteria;
import de.tum.cit.aet.hephaestus.reviews.workflows.WorkflowsInUse;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.PinnedPractice.Questions;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Whether a trial can try a version of a practice on an item. Only trials still run a practice (ADR 0118). */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class TrialGate {
    private final ReviewGate gate;
    private final ItemDescriptorRegistry items;
    private final WorkflowsInUse workflows;
    private final Criteria criteria;

    void require(ReviewWorkspace workspace, ItemSnapshot item) {
        if (workspace.id() != item.item().workspaceId())
            throw new InvalidInputException("The item belongs to another workspace.");
        gate.refusal(workspace, ReviewOrigin.TRIAL).ifPresent(skip -> {
            throw new ReviewRequestRejected(
                    ReviewRequestRejected.Reason.ITEM_INELIGIBLE, skip.refusal(), skip.eventReason());
        });
    }

    record Selection(Questions questions, boolean needsModel) {}

    Selection select(
            long workspaceId, ItemKind kind, long practiceVersionId, @Nullable Long versionId, @Nullable String key) {
        var matches = workflows.trials(workspaceId, kind, practiceVersionId, versionId);
        if (matches.isEmpty())
            throw ReviewRequestRejected.trialRefused(
                    versionId == null ? TrialRefusal.NO_MATCHING_WORKFLOW : TrialRefusal.CANNOT_RUN);
        if (matches.size() > 1) throw ReviewRequestRejected.trialRefused(TrialRefusal.MULTIPLE_MATCHING_WORKFLOWS);
        var workflow = matches.getFirst();
        if (key != null && !key.equals(workflow.key()))
            throw ReviewRequestRejected.trialRefused(TrialRefusal.CANNOT_RUN);
        var item = items.require(kind);
        var declared = criteria.of(workspaceId, workflow.versionId())
                .orElseThrow(() -> ReviewRequestRejected.trialRefused(TrialRefusal.CANNOT_RUN));
        var questions = declared.all().stream()
                .filter(one -> workflow.questions().contains(one.versionId()))
                .map(Criteria.Criterion::words)
                .toList();
        if (questions.isEmpty() || questions.size() != workflow.questions().size())
            throw ReviewRequestRejected.trialRefused(TrialRefusal.CANNOT_RUN);
        // A trial has one set of targets. Never attribute a question about a part to the author of the item.
        var roles = questions.stream()
                .map(one -> one.path("responsible"))
                .map(who -> "ITEM".equals(who.path("scope").asString(""))
                        ? who.required("role").asString()
                        : "")
                .distinct()
                .toList();
        if (roles.size() != 1) throw ReviewRequestRejected.trialRefused(TrialRefusal.CANNOT_RUN);
        var role = roles.getFirst();
        var about = WorkflowsInUse.itemRole(role);
        if (!item.reviewable()
                || (!role.isEmpty()
                        && (about == null || !items.declared(kind).roles().contains(about.person()))))
            throw ReviewRequestRejected.trialRefused(TrialRefusal.UNOFFERED_CAPABILITIES);
        var text = questions.stream()
                .map(one -> one.required("question").asString())
                .collect(Collectors.joining("\n"));
        var expectations = questions.stream()
                .map(one -> one.path("expectation").asString(""))
                .filter(value -> !value.isBlank())
                .collect(Collectors.joining("\n"));
        return new Selection(
                new Questions(
                        workflow.versionId(), about, text, expectations, RunSections.reads(item, declared.reads())),
                workflow.needsModel());
    }
}
