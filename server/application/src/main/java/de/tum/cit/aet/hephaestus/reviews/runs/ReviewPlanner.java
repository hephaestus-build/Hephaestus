package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.ai.models.run.model.PracticeModelPurpose;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemChecks;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.learning.contract.PracticeWorkflows;
import de.tum.cit.aet.hephaestus.learning.contract.ReadNeed;
import de.tum.cit.aet.hephaestus.learning.contract.WorkflowContentDTO;
import de.tum.cit.aet.hephaestus.learning.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.learning.spi.ReviewPracticeQueries.PracticeFacts;
import de.tum.cit.aet.hephaestus.learning.spi.ReviewPracticeQueries.PracticeVersionFacts;
import de.tum.cit.aet.hephaestus.learning.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceQueries.ReviewWorkspace;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.requests.spi.ReviewModelBindings;
import de.tum.cit.aet.hephaestus.reviews.requests.spi.ReviewModelBindings.RequesterAiRefusal;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRefusal;
import de.tum.cit.aet.hephaestus.reviews.review.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.reviews.runs.model.Review;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.BoundModelSlot;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.ReviewMethod;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Plans a review request: the practices it measures and those it withholds with their reasons, the frozen review
 * method of each, and the checks the review records.
 *
 * <p>The method of a practice holds only the models of the purposes that the practice names. A missing model stops only
 * practices that name it when a practice without a model can still run.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ReviewPlanner {
    private final ReviewRepository reviews;
    private final OwedPractices owed;
    private final ReviewPracticeQueries practices;
    private final PracticeWorkflows workflows;
    private final ProductItemQuery items;
    private final ReviewItemCoverage coverage;
    private final ReviewGate gate;
    private final ReviewModelBindings bindings;
    private final Removals removals;
    private final ReviewOccasions occasions;
    private final JsonMapper json;
    private final ReviewReadinessEdge readinessEdge;

    /**
     * @param gatedVersions the versions of all practices that the gate selects for an item review, before its results and readiness
     * @param methods the frozen method of each planned practice, by its id
     */
    record Plan(
            @Nullable Instant eventRecordedAt,
            List<PracticeVersionFacts> gatedVersions,
            List<SelectedPractice> planned,
            Map<Long, ReviewMethod> methods,
            ObjectNode checks) {}

    static boolean needsModel(@Nullable WorkflowContentDTO workflow) {
        if (workflow == null) return true;
        var meta = workflow.meta();
        return meta != null && !meta.models().isEmpty();
    }

    /** Before reading anyone's work, an outage can refuse the workspace only if every practice needs a model. */
    boolean hasProgramPractice(long workspaceId) {
        var versions = practices.inUse(workspaceId).stream()
                .filter(p -> !p.stopped())
                .map(p -> p.current().id())
                .collect(Collectors.toSet());
        return workflows.forVersions(workspaceId, versions).values().stream()
                .anyMatch(workflow -> workflow.meta() != null && !needsModel(workflow));
    }

    Plan plan(
            ReviewRequest request,
            ReviewWorkspace workspace,
            ItemRef ref,
            ItemSnapshot pinned,
            Map<UUID, Currentness> currentness) {
        return plan(request, workspace, ref, pinned, currentness, false);
    }

    /** Source readiness comes from the saved manifest. Never read the current checks for a saved trial. */
    Plan savedTrial(ReviewRequest request, ReviewWorkspace workspace, ItemSnapshot pinned) {
        if (request.kind() != ReviewKind.TRIAL) throw new IllegalArgumentException("Only a trial can use a saved case");
        return plan(request, workspace, pinned.item(), pinned, Map.of(), true);
    }

    private Plan plan(
            ReviewRequest request,
            ReviewWorkspace workspace,
            ItemRef ref,
            ItemSnapshot pinned,
            Map<UUID, Currentness> currentness,
            boolean saved) {
        var occasion = ReviewServiceImpl.occasion(request);
        Instant eventRecordedAt = null;
        var occasions = new HashSet<>(request.occasions());
        if (request.eventId() != null) {
            var fact = items.requireEvent(request.workspaceId(), request.itemId(), request.eventId(), pinned.version());
            // A concurrent offer of the occasion may have decided it since this one was admitted: it gets no review.
            if (this.occasions
                    .find(request.workspaceId(), request.eventId())
                    .map(event -> event.state().isTerminal())
                    .orElse(true))
                throw new ReviewRequestRejected(
                        ReviewRequestRejected.Reason.REQUEST_CONFLICT, "The occasion was already decided.");
            occasions.add(new ItemEventName(fact.name()));
            if (!this.occasions.undated(request.workspaceId(), request.eventId())) eventRecordedAt = fact.recordedAt();
        }
        List<PracticeFacts> selected;
        List<PracticeVersionFacts> gatedVersions;
        Function<PracticeFacts, PracticeVersionFacts> versionFor;
        if (request.kind() == ReviewKind.TRIAL) {
            // Loaded by its id, as a draft practice is loaded nowhere else; the trial tries the version it names. A
            // practice deleted since the trial named it answers as a practice that never existed.
            long practiceId = request.practiceIds().getFirst();
            var practice = practices
                    .forTrial(request.workspaceId(), practiceId)
                    .orElseThrow(() -> new EntityNotFoundException("Practice", practiceId));
            var pin = trialVersion(request, practice);
            versionFor = ignored -> pin;
            selected = switch (gate.trial(workspace, pinned, practice, pin)) {
                case GateDecision.Skip skip -> {
                    var refusal = skip.trialRefusal();
                    throw refusal != null
                            ? ReviewRequestRejected.trialRefused(refusal)
                            : new ReviewRequestRejected(
                                    ReviewRequestRejected.Reason.ITEM_INELIGIBLE, skip.refusal(), skip.eventReason());
                }
                case GateDecision.Run run -> run.matchedPractices();
            };
            gatedVersions = List.of(pin);
        } else {
            boolean event = request.origin() == ReviewOrigin.EVENT;
            Set<Long> carried =
                    event ? owed.ofItem(request.workspaceId(), request.itemId(), ReviewWithholdings.CARRIED) : Set.of();
            selected = switch (gate.evaluate(
                    workspace, pinned, request.origin(), occasions, carried, request.practiceIds())) {
                case GateDecision.Skip skip ->
                    throw new ReviewRequestRejected(
                            ReviewRequestRejected.Reason.ITEM_INELIGIBLE,
                            ReviewRefusal.NO_PRACTICE,
                            skip.eventReason());
                case GateDecision.Run run -> run.matchedPractices();
            };
            versionFor = PracticeFacts::current;
            gatedVersions = selected.stream().map(versionFor).toList();
            if (event) selected = readinessEdge.pending(pinned, occasions, selected, currentness);
        }
        if (selected.isEmpty()
                || (!request.practiceIds().isEmpty()
                        && (selected.size() != request.practiceIds().size()
                                || !selected.stream()
                                        .map(PracticeFacts::id)
                                        .toList()
                                        .containsAll(request.practiceIds()))))
            throw new ReviewRequestRejected(
                    ReviewRequestRejected.Reason.ITEM_INELIGIBLE, ReviewRefusal.PRACTICES_NOT_ELIGIBLE);
        var checksOfItem = items.checks(ref.kind()).orElse(null);
        var checksSource = checksOfItem == null ? null : checksOfItem.source();
        // Read once, and only when a selected practice needs the checks settled: the checks its capture will read.
        ItemChecks headChecks = !saved
                        && checksOfItem != null
                        && selected.stream()
                                .anyMatch(p -> needsChecks(definition(versionFor.apply(p)), checksOfItem.source()))
                ? checksOfItem.checks(pinned, occasion)
                : ItemChecks.SETTLED;
        var itemCoverage = coverage.of(workspace, pinned);
        var packages = workflows.forVersions(
                request.workspaceId(),
                selected.stream().map(p -> versionFor.apply(p).id()).collect(Collectors.toSet()));
        var planned = selected.stream()
                .map(p -> {
                    var version = versionFor.apply(p);
                    var workflow = packages.get(version.id());
                    boolean needsModel = needsModel(workflow);
                    return selection(p, version, needsModel, itemCoverage, checksSource, headChecks);
                })
                .toList();
        if (refusedByOwnChoice(request, planned, itemCoverage))
            throw ownAiChoiceRefusal(bindings, request.workspaceId(), Objects.requireNonNull(request.requestedById()));
        var reasons = new HashSet<@Nullable String>();
        planned.forEach(plan -> reasons.add(plan.reason()));
        refuseWorkThatNoPracticeReviews(reasons);
        // A trial with nothing to try would end at once; it is refused instead, with the reason it could not run.
        if (request.kind() == ReviewKind.TRIAL && planned.getFirst().reason() != null) {
            var refusal =
                    new ReviewRequestRejected(ReviewRequestRejected.Reason.ITEM_INELIGIBLE, ReviewRefusal.CANNOT_TRY);
            refusal.getBody().setProperty("withheldReason", planned.getFirst().reason());
            throw refusal;
        }
        var developers = new ArrayList<@Nullable Long>();
        for (var plan : planned) {
            if (plan.reason() != null) continue;
            if (plan.roles().isEmpty()) developers.add(null);
            else developers.addAll(plan.roles());
        }
        // A board and a question are the requester's own words, so their full AI choice decides who may read them. The
        // question of a session is no person's words.
        Long requester = ref.kind().isCapturedWork() || (request.question() != null && !request.bySession())
                ? Objects.requireNonNull(request.requestedById())
                : null;
        if (requester != null)
            bindings.requesterRefusal(request.workspaceId(), requester).ifPresent(refused -> {
                throw requesterRefusal(refused);
            });
        var models = requester != null
                ? bindings.modelsForRequester(request.workspaceId(), requester, developers)
                : bindings.models(request.workspaceId(), developers);
        if (models.size() != 1 || !models.getFirst().slot().equals(PracticeModelPurpose.REVIEW_AGENT.slot()))
            throw new ReviewRequestRejected(
                    ReviewRequestRejected.Reason.MODEL_UNAVAILABLE,
                    "The review method must contain the one frozen review slot.");
        if (!developers.isEmpty() && models.getFirst().model() == null) {
            var people = developers.stream().filter(Objects::nonNull).collect(Collectors.toCollection(HashSet::new));
            if (requester != null) people.add(requester);
            if (planned.stream().noneMatch(p -> p.reason() == null && !p.needsModel())
                    || bindings.choiceExcludesReadyModel(request.workspaceId(), developers)
                    || !removals.removedAccounts(people).isEmpty()) throw ReviewRequestRejected.modelUnavailable();
            planned = planned.stream().map(SelectedPractice::withoutModel).toList();
        }
        var methods = methods(planned, models);
        ObjectNode checks = json.createObjectNode();
        var answer = request.commentAnswer();
        if (answer != null)
            checks.putObject(Review.COMMENT_ANSWER)
                    .put("kind", answer.kind().name())
                    .put("commentId", answer.commentId())
                    .put("thread", answer.thread());
        return new Plan(eventRecordedAt, gatedVersions, planned, methods, checks);
    }

    private Map<Long, ReviewMethod> methods(List<SelectedPractice> planned, List<BoundModelSlot> bound) {
        var byModels = new HashMap<List<BoundModelSlot>, ReviewMethod>();
        var methods = new HashMap<Long, ReviewMethod>();
        for (var plan : planned)
            methods.put(
                    plan.practice().id(),
                    byModels.computeIfAbsent(
                            plan.needsModel() ? bound : List.of(),
                            models ->
                                    new ReviewMethod(1, reviews.modelDigest(json.writeValueAsString(models)), models)));
        return methods;
    }

    /**
     * Whether the AI choice of the person who asks keeps every selected practice from a ready model. Only that person
     * reads the cause. For anyone else the practices are withheld as they are for a person who chose No AI, because the
     * choice is private (ADR 0125 decision 1).
     */
    private boolean refusedByOwnChoice(
            ReviewRequest request, List<SelectedPractice> planned, ReviewItemCoverage.Covered covered) {
        var requester = request.requestedById();
        return requester != null
                && planned.stream()
                        .allMatch(plan -> covered.refusedFor(
                                        definition(plan.version()).about())
                                .contains(requester));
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

    private static ReviewRequestRejected declined(ReviewRefusal words) {
        return new ReviewRequestRejected(
                ReviewRequestRejected.Reason.MEMBER_AI_DECLINED, words, ReviewRequestReason.MEMBER_AI_DECLINED);
    }

    private PracticeDefinition definition(PracticeVersionFacts version) {
        return json.convertValue(version.definition(), PracticeDefinition.class);
    }

    /**
     * The version that the request measures: the current one, or for a trial the version it names. A version of
     * another practice or another workspace answers as a practice that does not exist, so the answer tells nothing of
     * where the version is.
     */
    private PracticeVersionFacts trialVersion(ReviewRequest request, PracticeFacts practice) {
        var named = request.practiceVersionId();
        if (named == null) return practice.current();
        var pin = PracticeVersionFacts.pinned(
                practices.versions(request.workspaceId(), Set.of(named)), practice.id(), named);
        if (pin == null) throw new EntityNotFoundException("Practice", named);
        return pin;
    }

    /** An optional read of the checks never waits: the practice judges without them, as it would with none. */
    private static boolean needsChecks(PracticeDefinition definition, SourceKind checksSource) {
        return definition.reads().sources().stream()
                .anyMatch(read -> read.source().equals(checksSource) && read.need() != ReadNeed.OPTIONAL);
    }

    private static @Nullable String readiness(
            PracticeDefinition definition, @Nullable SourceKind checksSource, ItemChecks checks) {
        if (checksSource == null || !needsChecks(definition, checksSource)) return null;
        return switch (checks) {
            case SETTLED -> null;
            case PENDING -> ReviewWithholdings.CHECKS_PENDING;
            case AWAITING_APPROVAL -> ReviewWithholdings.CHECKS_AWAITING_APPROVAL;
            case NONE_REPORTED -> ReviewWithholdings.NO_CHECKS_REPORTED;
        };
    }

    private SelectedPractice selection(
            PracticeFacts practice,
            PracticeVersionFacts version,
            boolean needsModel,
            ReviewItemCoverage.Covered itemCoverage,
            @Nullable SourceKind checksSource,
            ItemChecks checks) {
        var definition = definition(version);
        var holders = itemCoverage.holders(definition.about());
        String reason = holders.reason();
        if (reason == null) reason = readiness(definition, checksSource, checks);
        return new SelectedPractice(practice, version, needsModel, holders.accounts(), reason);
    }

    static boolean hasBaseBranch(ItemKind kind) {
        return kind.isChange() || ReviewWriters.isReview(kind);
    }

    /**
     * Refuses a member's request that {@link #plan} would refuse for the review scope, for work by a bot, for the
     * member's own AI choice, or for the budget. It plans nothing and does not read the checks. It never depends on the
     * AI choice of another person: where that choice withholds every practice, the request itself records a review.
     */
    void requireReviewable(
            ReviewWorkspace workspace,
            ItemSnapshot pinned,
            List<PracticeFacts> matched,
            long requester,
            boolean budgetAvailable) {
        var covered = coverage.whateverPeopleChose(workspace, pinned);
        if (matched.stream().allMatch(p -> isAbout(definition(p.current()), requester, covered))
                && bindings.choiceExcludesReadyModel(workspace.id(), List.<@Nullable Long>of(requester)))
            throw ownAiChoiceRefusal(bindings, workspace.id(), requester);
        var reasons = new HashSet<@Nullable String>();
        matched.forEach(p ->
                reasons.add(covered.holders(definition(p.current()).about()).reason()));
        refuseWorkThatNoPracticeReviews(reasons);
        if (budgetAvailable) return;
        var packages = workflows.forVersions(
                workspace.id(), matched.stream().map(p -> p.current().id()).collect(Collectors.toSet()));
        if (matched.stream()
                .anyMatch(p -> needsModel(packages.get(p.current().id()))
                        && covered.holders(definition(p.current()).about()).reason() == null))
            throw ReviewRequestRejected.budgetUnavailable();
    }

    private static boolean isAbout(PracticeDefinition practice, long account, ReviewItemCoverage.Covered covered) {
        var role = practice.about();
        return role != null && covered.accounts().getOrDefault(role, List.of()).contains(account);
    }

    /**
     * Selection that leaves no practice to run and none to carry to a later edge starts no review. When a bot holds the
     * role or the work is out of scope, the event or the request is refused with that reason, so the work does not read
     * as not ready. Withholdings that a later edge lifts, such as pending checks, still record a review, whose withheld
     * practices that edge carries.
     */
    private static void refuseWorkThatNoPracticeReviews(Set<@Nullable String> reasons) {
        if (reasons.contains(null) || reasons.stream().anyMatch(ReviewWithholdings.CARRIED::contains)) return;
        ReviewRequestReason refusal;
        if (reasons.contains(ReviewWithholdings.BOT_REVIEWER)) refusal = ReviewRequestReason.BOT_REVIEWER;
        else if (reasons.contains(ReviewWithholdings.BOT_AUTHOR)) refusal = ReviewRequestReason.BOT_AUTHOR;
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

    record SelectedPractice(
            PracticeFacts practice,
            PracticeVersionFacts version,
            boolean needsModel,
            List<Long> roles,
            @Nullable String reason) {
        SelectedPractice withoutModel() {
            if (reason != null || !needsModel) return this;
            return new SelectedPractice(
                    practice, version, needsModel, roles, ReviewStopReason.MODEL_UNAVAILABLE.name());
        }
    }
}
