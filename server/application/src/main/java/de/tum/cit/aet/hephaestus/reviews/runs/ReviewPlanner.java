package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.ai.models.run.model.PracticeModelPurpose;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceQueries.ReviewWorkspace;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.requests.GateDecision;
import de.tum.cit.aet.hephaestus.reviews.review.OwedWorkflows;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRefusal;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestRejected;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewModelBindings;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewModelBindings.RequesterAiRefusal;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.reviews.workflows.WorkflowInUse;
import de.tum.cit.aet.hephaestus.reviews.workflows.WorkflowsInUse;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.BoundModelSlot;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.ReviewMethod;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Plans a Review of work: the Workflows that it runs and those that it withholds with their reasons, the people whom
 * each can name, and the frozen method of each. A missing model stops only the Workflows that need one.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ReviewPlanner {
    private final ReviewRepository reviews;
    private final OwedWorkflows owed;
    private final WorkflowsInUse workflows;
    private final ProductItemQuery items;
    private final ReviewItemCoverage coverage;
    private final ReviewGate gate;
    private final ReviewModelBindings bindings;
    private final Removals removals;
    private final ReviewOccasions occasions;
    private final JsonMapper json;
    private final ReviewReadinessEdge readinessEdge;

    record Plan(
            @Nullable Instant eventRecordedAt, List<Selected> planned, List<BoundModelSlot> models, ObjectNode checks) {
        boolean needsModel() {
            return planned.stream()
                    .anyMatch(one -> one.reason() == null && one.workflow().needsModel());
        }
    }

    /**
     * @param people who holds each role that the questions are about
     * @param reason why it is withheld, or null
     */
    record Selected(
            WorkflowInUse workflow,
            Map<AboutRole, List<Long>> people,
            @Nullable String reason) {
        private List<@Nullable Long> developers() {
            if (reason != null) return List.of();
            var developers = new ArrayList<@Nullable Long>();
            people.values().forEach(developers::addAll);
            if (developers.isEmpty()) developers.add(null);
            return developers;
        }

        private Selected withoutModel() {
            return reason != null || !workflow.needsModel()
                    ? this
                    : new Selected(workflow, people, ReviewStopReason.MODEL_UNAVAILABLE.name());
        }
    }

    /** Before reading anyone's work, an outage can refuse the workspace only if every Workflow needs a model. */
    boolean hasWorkflowWithoutModel(long workspaceId) {
        return workflows.all(workspaceId).stream().anyMatch(workflow -> !workflow.needsModel());
    }

    Plan plan(ReviewRequest request, ReviewWorkspace workspace, ItemRef ref, ItemSnapshot pinned) {
        boolean event = request.origin() == ReviewOrigin.EVENT;
        var occasions = new HashSet<>(request.occasions());
        Instant recordedAt = null;
        Instant ordered = null;
        if (request.eventId() != null) {
            var fact = items.requireEvent(request.workspaceId(), request.itemId(), request.eventId(), pinned.version());
            // A concurrent offer of the occasion may have decided it since this one was admitted: it gets no review.
            if (this.occasions
                    .find(request.workspaceId(), request.eventId())
                    .map(found -> found.state().isTerminal())
                    .orElse(true))
                throw new ReviewRequestRejected(
                        ReviewRequestRejected.Reason.REQUEST_CONFLICT, "The occasion was already decided.");
            occasions.add(EventType.of(fact.name()));
            recordedAt = fact.recordedAt();
            if (!this.occasions.undated(request.workspaceId(), request.eventId())) ordered = recordedAt;
        }
        Set<String> carried =
                event ? owed.ofItem(request.workspaceId(), request.itemId(), ReviewWithholdings.CARRIED) : Set.of();
        var selected = switch (gate.evaluate(
                workspace, pinned, request.origin(), occasions, carried, request.workflows())) {
            case GateDecision.Skip skip ->
                throw new ReviewRequestRejected(
                        ReviewRequestRejected.Reason.ITEM_INELIGIBLE, ReviewRefusal.NO_PRACTICE, skip.eventReason());
            case GateDecision.Run run -> run.workflows();
        };
        if (event) selected = readinessEdge.pending(pinned, occasions, selected, Objects.requireNonNull(recordedAt));
        if (!request.workflows().isEmpty()
                && selected.size() != request.workflows().size())
            throw new ReviewRequestRejected(
                    ReviewRequestRejected.Reason.ITEM_INELIGIBLE, ReviewRefusal.PRACTICES_NOT_ELIGIBLE);
        var covered = coverage.of(workspace, pinned);
        var planned =
                selected.stream().map(workflow -> selection(workflow, covered)).toList();
        var requestedBy = request.requestedById();
        // Only the person who asks reads the cause. For anyone else the Workflows are withheld as they are for a person
        // who chose No AI, because the choice is private (ADR 0125 decision 1).
        if (requestedBy != null
                && selected.stream()
                        .allMatch(workflow -> refused(workflow, covered).contains(requestedBy)))
            throw ownAiChoiceRefusal(bindings, request.workspaceId(), requestedBy);
        refuseWorkThatNobodyReviews(reasons(planned));
        var developers = new ArrayList<@Nullable Long>();
        planned.forEach(one -> developers.addAll(one.developers()));
        var requester = ownWordsOf(request, ref.kind());
        var models = models(request.workspaceId(), requester, developers);
        if (!developers.isEmpty() && models.getFirst().model() == null) {
            var people = developers.stream().filter(Objects::nonNull).collect(Collectors.toCollection(HashSet::new));
            if (requester != null) people.add(requester);
            if (planned.stream()
                            .noneMatch(one ->
                                    one.reason() == null && !one.workflow().needsModel())
                    || bindings.choiceExcludesReadyModel(request.workspaceId(), developers)
                    || !removals.removedAccounts(people).isEmpty()) throw ReviewRequestRejected.modelUnavailable();
            planned = planned.stream().map(Selected::withoutModel).toList();
        }
        ObjectNode checks = json.createObjectNode();
        var answer = request.commentAnswer();
        if (answer != null)
            checks.putObject(Review.COMMENT_ANSWER)
                    .put("kind", answer.kind().name())
                    .put("commentId", answer.commentId())
                    .put("thread", answer.thread());
        return new Plan(ordered, planned, models, checks);
    }

    /** The method holds a model only when the questions need one. */
    ReviewMethod method(boolean needsModel, List<BoundModelSlot> bound) {
        List<BoundModelSlot> models = needsModel ? bound : List.of();
        return new ReviewMethod(1, reviews.modelDigest(json.writeValueAsString(models)), models);
    }

    /**
     * The person whose own words the review reads, so that their full AI choice decides who may read them: a board, and
     * a question. The question of a session is no person's words.
     */
    static @Nullable Long ownWordsOf(ReviewRequest request, ItemKind kind) {
        return kind.isCapturedWork() || (request.question() != null && !request.bySession())
                ? Objects.requireNonNull(request.requestedById())
                : null;
    }

    List<BoundModelSlot> models(long workspaceId, @Nullable Long requester, List<@Nullable Long> developers) {
        if (requester != null)
            bindings.requesterRefusal(workspaceId, requester).ifPresent(refused -> {
                throw requesterRefusal(refused);
            });
        var models = requester != null
                ? bindings.modelsForRequester(workspaceId, requester, developers)
                : bindings.models(workspaceId, developers);
        if (models.size() != 1 || !models.getFirst().slot().equals(PracticeModelPurpose.REVIEW_AGENT.slot()))
            throw new ReviewRequestRejected(
                    ReviewRequestRejected.Reason.MODEL_UNAVAILABLE,
                    "The review method must contain the one frozen review slot.");
        return models;
    }

    /**
     * A question about a role that nobody holds stays open in the answers, so only a Workflow whose every role is empty
     * is withheld. The AI choice of one holder withholds it whole, because the model reads the work of all of them.
     */
    private static Selected selection(WorkflowInUse workflow, ReviewItemCoverage.Covered covered) {
        if (!refused(workflow, covered).isEmpty())
            return new Selected(workflow, Map.of(), ReviewWithholdings.ROLE_UNAVAILABLE);
        if (workflow.roles().isEmpty())
            return new Selected(workflow, Map.of(), covered.holders(null).reason());
        var people = new EnumMap<AboutRole, List<Long>>(AboutRole.class);
        String reason = null;
        for (var role : workflow.roles().stream().sorted().toList()) {
            var holders = covered.holders(role);
            if (holders.reason() == null) people.put(role, holders.accounts());
            else if (reason == null) reason = holders.reason();
        }
        return new Selected(workflow, people, people.isEmpty() ? reason : null);
    }

    /** The people whose AI choice keeps the Workflow from the item. */
    private static Set<Long> refused(WorkflowInUse workflow, ReviewItemCoverage.Covered covered) {
        var refused = new HashSet<>(covered.refusedFor(null));
        for (var role : workflow.roles()) refused.addAll(covered.refusedFor(role));
        return refused;
    }

    /**
     * The refusal of a request for the person's own work. In a personal workspace, a choice that is still missing also
     * keeps each model from the work, and then the person declined nothing.
     */
    static ReviewRequestRejected ownAiChoiceRefusal(ReviewModelBindings bindings, long workspaceId, long accountId) {
        var refusal = requesterRefusal(
                bindings.requesterRefusal(workspaceId, accountId)
                                .filter(RequesterAiRefusal.NO_CHOICE::equals)
                                .isPresent()
                        ? RequesterAiRefusal.NO_CHOICE
                        : RequesterAiRefusal.NO_AI);
        refusal.getBody()
                .setProperty(
                        "withheldReason",
                        Objects.requireNonNull(refusal.eventReason()).name());
        return refusal;
    }

    /** Only the person who chose reads this refusal, so each cause has its own words. */
    static ReviewRequestRejected requesterRefusal(RequesterAiRefusal refused) {
        return switch (refused) {
            case NO_CHOICE ->
                new ReviewRequestRejected(
                        ReviewRequestRejected.Reason.MEMBER_AI_NOT_CHOSEN,
                        ReviewRefusal.NO_AI_CHOICE,
                        ReviewRequestReason.MEMBER_AI_NOT_CHOSEN);
            case NO_AI -> declined(ReviewRefusal.OWN_AI_CHOICE);
            case NO_ALLOWED_MODEL -> declined(ReviewRefusal.NO_ALLOWED_AI);
        };
    }

    ReviewRequestRejected ownAiChoiceRefusal(long workspaceId, long accountId) {
        return ownAiChoiceRefusal(bindings, workspaceId, accountId);
    }

    private static ReviewRequestRejected declined(ReviewRefusal words) {
        return new ReviewRequestRejected(
                ReviewRequestRejected.Reason.MEMBER_AI_DECLINED, words, ReviewRequestReason.MEMBER_AI_DECLINED);
    }

    /**
     * Refuses a member's request that {@link #plan} would refuse for the review scope, for work by a bot, for the
     * member's own AI choice, or for the budget. It plans nothing. It never depends on the AI choice of another person:
     * where that choice withholds every Workflow, the request itself records a review.
     */
    void requireReviewable(
            ReviewWorkspace workspace,
            ItemSnapshot pinned,
            List<WorkflowInUse> matched,
            long requester,
            boolean budgetAvailable) {
        var covered = coverage.whateverPeopleChose(workspace, pinned);
        if (matched.stream()
                        .allMatch(workflow -> workflow.roles().stream()
                                .anyMatch(role -> covered.accounts()
                                        .getOrDefault(role, List.of())
                                        .contains(requester)))
                && bindings.choiceExcludesReadyModel(workspace.id(), List.<@Nullable Long>of(requester)))
            throw ownAiChoiceRefusal(bindings, workspace.id(), requester);
        var planned =
                matched.stream().map(workflow -> selection(workflow, covered)).toList();
        refuseWorkThatNobodyReviews(reasons(planned));
        if (!budgetAvailable
                && planned.stream()
                        .anyMatch(one -> one.reason() == null && one.workflow().needsModel()))
            throw ReviewRequestRejected.budgetUnavailable();
    }

    private static Set<@Nullable String> reasons(List<Selected> planned) {
        var reasons = new HashSet<@Nullable String>();
        planned.forEach(one -> reasons.add(one.reason()));
        return reasons;
    }

    /**
     * A selection that runs nothing starts no review when a bot holds the role or the work is out of scope: the event or
     * the request is refused with that reason. Otherwise a review is recorded, so that a later edge carries what it
     * withheld.
     */
    static void refuseWorkThatNobodyReviews(Set<@Nullable String> reasons) {
        if (reasons.contains(null) || reasons.stream().anyMatch(ReviewWithholdings.CARRIED::contains)) return;
        ReviewRequestReason refusal;
        if (reasons.contains(ReviewWithholdings.BOT_AUTHOR)) refusal = ReviewRequestReason.BOT_AUTHOR;
        else if (reasons.contains(ReviewWithholdings.OUTSIDE_REVIEW_SCOPE))
            refusal = ReviewRequestReason.OUT_OF_REVIEW_SCOPE;
        else return;
        throw new ReviewRequestRejected(
                ReviewRequestRejected.Reason.ITEM_INELIGIBLE,
                refusal == ReviewRequestReason.OUT_OF_REVIEW_SCOPE
                        ? ReviewRefusal.OUT_OF_REVIEW_SCOPE
                        : ReviewRefusal.BOT_WORK,
                refusal);
    }
}
