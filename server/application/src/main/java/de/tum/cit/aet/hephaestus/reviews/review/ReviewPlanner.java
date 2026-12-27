package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.agentruns.run.model.PracticeModelPurpose;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.PinnedWorkflow;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeLevel;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeWorkflows;
import de.tum.cit.aet.hephaestus.practices.contract.ReadNeed;
import de.tum.cit.aet.hephaestus.practices.contract.ReviewedByKind;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries.PracticeFacts;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries.PracticeVersionFacts;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReads;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.BoundModelSlot;
import de.tum.cit.aet.hephaestus.reviews.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewMethod;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewModelBindings;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewModelBindings.RequesterAiRefusal;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.reviews.spi.WorkflowInvocation;
import de.tum.cit.aet.hephaestus.work.contract.WorkItems;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemChecks;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventState;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.work.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.RoleHolder;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries.ReviewWorkspace;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Plans a review request: the practices it measures and those it withholds with their reasons, the frozen review
 * method of each, and the checks the review records.
 *
 * <p>The method of a practice holds only the models of the purposes that the practice names. The review's job freezes
 * the workspace's review model in any case, also when no practice names a purpose, because the feedback of the review is
 * composed with it. That model is not part of the method of a practice that names no purpose, so a change of the review
 * model neither changes that practice's model digest nor stops the reuse of its results.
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
    private final PracticeReviewCoverageService coverage;
    private final ReviewGate gate;
    private final AccountIdentityQuery identities;
    private final ReviewModelBindings bindings;
    private final WorkItems itemRows;
    private final JsonMapper json;
    private final ReviewReadinessEdge readinessEdge;

    /**
     * @param gatedVersions the versions of all practices that the gate selects for an item review, before its results and readiness
     * @param methods the frozen method of each planned practice, by its id
     */
    record Plan(
            @Nullable Instant occurredAt,
            List<PracticeVersionFacts> gatedVersions,
            List<SelectedPractice> planned,
            Map<Long, ReviewMethod> methods,
            ObjectNode checks) {}

    /**
     * The model purposes that the package lists for the practice. Only an item review runs the package: without a run of
     * one, an agent reviews with the practice, so it needs that purpose too.
     */
    static List<String> namedPurposes(@Nullable PinnedWorkflow pinned, ReviewKind kind) {
        var agent = PracticeModelPurpose.REVIEW_AGENT.purpose();
        if (pinned == null) return List.of(agent);
        var listed = Objects.requireNonNull(pinned.workflow().modelPurposes().get(pinned.practiceKey()));
        return kind == ReviewKind.ITEM
                ? listed
                : Stream.concat(Stream.of(agent), listed.stream()).distinct().toList();
    }

    Plan plan(
            ReviewRequest request,
            ReviewWorkspace workspace,
            ItemRef ref,
            ItemSnapshot pinned,
            Map<UUID, Currentness> currentness) {
        var occasion = ReviewServiceImpl.occasion(request);
        Instant occurredAt = null;
        var occasions = new HashSet<>(request.occasions());
        if (request.eventId() != null) {
            var fact = itemRows.event(request.workspaceId(), request.itemId(), request.eventId());
            // A concurrent offer of the occasion may have decided it since this one was admitted: it gets no review.
            if (ItemEventState.valueOf(fact.state()).isTerminal())
                throw new ReviewRequestRejected(
                        ReviewRequestRejected.Reason.REQUEST_CONFLICT, "The occasion was already decided.");
            if (!pinned.version().value().equals(fact.itemVersion()))
                throw new ReviewRequestRejected(
                        ReviewRequestRejected.Reason.REQUEST_CONFLICT, "The event version does not match the review.");
            occasions.add(new ItemEventName(fact.name()));
            occurredAt = fact.occurredAt();
        }
        List<PracticeFacts> selected;
        List<PracticeVersionFacts> gatedVersions = List.of();
        Function<PracticeFacts, PracticeVersionFacts> versionFor;
        if (request.kind() == ReviewKind.SCAN) {
            if (!coverage.admitsRepositoryItem(workspace, ref.itemId()))
                throw new ReviewRequestRejected(
                        ReviewRequestRejected.Reason.ITEM_INELIGIBLE,
                        ReviewRefusal.REPOSITORY_OUT_OF_SCOPE,
                        ReviewRequestReason.OUT_OF_REVIEW_SCOPE);
            if (!items.isScanScope(ref.kind()))
                throw new ReviewRequestRejected(
                        ReviewRequestRejected.Reason.ITEM_INELIGIBLE, ReviewRefusal.SCAN_NEEDS_REPOSITORY);
            versionFor = PracticeFacts::current;
            selected = practices.inUse(request.workspaceId()).stream()
                    .filter(p -> !p.stopped())
                    .filter(p -> {
                        var d = json.convertValue(p.current().definition(), PracticeDefinition.class);
                        if (d.reviewedBy().by() != ReviewedByKind.HEPHAESTUS) return false;
                        // A practice reviews the files that its scan lists, or the repository itself (ADR 0167 decision
                        // 5).
                        return d.scan() != null || items.isScanScope(p.kind());
                    })
                    .filter(p -> request.practiceIds().isEmpty()
                            || request.practiceIds().contains(p.id()))
                    .sorted(Comparator.comparingLong(PracticeFacts::id))
                    .toList();
            if (selected.isEmpty())
                throw new ReviewRequestRejected(
                        ReviewRequestRejected.Reason.ITEM_INELIGIBLE,
                        ReviewRefusal.PRACTICES_NOT_ELIGIBLE,
                        ReviewRequestReason.NO_ACTIVE_PRACTICE);
        } else if (request.kind() == ReviewKind.TRIAL) {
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
        var checksOfItem =
                request.kind().checksOneItem() ? items.checks(ref.kind()).orElse(null) : null;
        var checksSource = checksOfItem == null ? null : checksOfItem.source();
        // Read once, and only when a selected practice needs the checks settled: the checks its capture will read.
        ItemChecks headChecks = checksOfItem != null
                        && selected.stream()
                                .anyMatch(p -> needsChecks(definition(versionFor.apply(p)), checksOfItem.source()))
                ? checksOfItem.checks(pinned, occasion)
                : ItemChecks.SETTLED;
        // Read once for every practice: the review scope, the eligible members, the item's repository and its people.
        var itemCoverage = request.kind().checksOneItem() ? itemCoverage(workspace, pinned) : null;
        var packages = workflows.pinned(
                request.workspaceId(),
                selected.stream().map(p -> versionFor.apply(p).id()).collect(Collectors.toSet()));
        var planned = selected.stream()
                .map(p -> {
                    var version = versionFor.apply(p);
                    var models = PracticeModels.of(namedPurposes(packages.get(version.id()), request.kind()));
                    return selection(
                            p, version, models, request.kind(), pinned, itemCoverage, checksSource, headChecks);
                })
                .toList();
        if (itemCoverage != null && refusedByOwnChoice(request, planned, itemCoverage)) throw ownAiChoiceRefusal();
        refuseWorkThatNoPracticeReviews(planned);
        // A scan lists the files of its commit for its file practices; without one it has nothing to list.
        if (request.kind() == ReviewKind.SCAN && planned.stream().noneMatch(p -> p.level() == PracticeLevel.MEMBER))
            throw new ReviewRequestRejected(
                    ReviewRequestRejected.Reason.ITEM_INELIGIBLE,
                    ReviewRefusal.SCAN_NEEDS_FILE_PRACTICE,
                    ReviewRequestReason.NO_ACTIVE_PRACTICE);
        // A trial with nothing to try would end at once; it is refused instead, with the reason it could not run.
        if (request.kind() == ReviewKind.TRIAL && planned.getFirst().reason() != null) {
            var refusal =
                    new ReviewRequestRejected(ReviewRequestRejected.Reason.ITEM_INELIGIBLE, ReviewRefusal.CANNOT_TRY);
            refusal.getBody().setProperty("withheldReason", planned.getFirst().reason());
            throw refusal;
        }
        // No later event lifts this reason, so a review of these practices alone would only end empty.
        if (planned.stream().allMatch(p -> ReviewWithholdings.MODEL_PURPOSE_UNKNOWN.equals(p.reason()))) {
            var refusal = new ReviewRequestRejected(
                    ReviewRequestRejected.Reason.ITEM_INELIGIBLE,
                    ReviewRefusal.NO_PRACTICE,
                    ReviewRequestReason.NO_ACTIVE_PRACTICE);
            refusal.getBody().setProperty("withheldReason", ReviewWithholdings.MODEL_PURPOSE_UNKNOWN);
            throw refusal;
        }
        var developers = new ArrayList<@Nullable Long>();
        for (var plan : planned) {
            if (plan.reason() == null)
                developers.add(plan.roles().size() == 1 ? plan.roles().getFirst() : null);
        }
        Long requester = ref.kind().isCapturedWork() ? Objects.requireNonNull(request.requestedById()) : null;
        if (requester != null)
            bindings.requesterRefusal(request.workspaceId(), requester).ifPresent(refused -> {
                throw requesterRefusal(refused);
            });
        var models = requester != null
                ? bindings.modelsForRequester(request.workspaceId(), requester)
                : bindings.models(request.workspaceId(), developers);
        if (models.size() != 1 || !models.getFirst().slot().equals(PracticeModelPurpose.REVIEW_AGENT.slot()))
            throw new ReviewRequestRejected(
                    ReviewRequestRejected.Reason.MODEL_UNAVAILABLE,
                    "The review method must contain the one frozen review slot.");
        if (!developers.isEmpty() && models.getFirst().model() == null) throw ReviewRequestRejected.modelUnavailable();
        var methods = methods(planned, models);
        ObjectNode checks = json.createObjectNode();
        checks.put("reuse", request.reuse());
        var answer = request.commentAnswer();
        if (answer != null)
            checks.putObject(Review.COMMENT_ANSWER)
                    .put("kind", answer.kind().name())
                    .put("commentId", answer.commentId())
                    .put("address", answer.address());
        if (request.kind() == ReviewKind.ITEM) {
            var invocations = invocations(planned, packages, this::definition);
            if (!invocations.isEmpty()) checks.set(Review.INVOCATIONS, json.valueToTree(invocations));
        }
        if (request.kind() == ReviewKind.SCAN) {
            var branch = pinned.state().get("defaultBranch");
            if (branch == null || branch.isBlank())
                throw new ReviewRequestRejected(
                        ReviewRequestRejected.Reason.SOURCE_UNAVAILABLE,
                        "The repository default branch is unavailable.");
            checks.put("ref", branch);
            if (request.scanRef() != null && !request.scanRef().equals(branch)) {
                var refusal = new ReviewRequestRejected(
                        ReviewRequestRejected.Reason.REF_UNSUPPORTED, ReviewRefusal.DEFAULT_BRANCH_ONLY);
                refusal.getBody().setProperty("supportedRef", branch);
                throw refusal;
            }
            if (request.expectedVersion() != null
                    && !request.expectedVersion().equals(pinned.version().value())) {
                var refusal = new ReviewRequestRejected(
                        ReviewRequestRejected.Reason.VERSION_CHANGED, "The repository version changed.");
                refusal.getBody().setProperty("currentVersion", pinned.version().value());
                throw refusal;
            }
        }
        return new Plan(occurredAt, gatedVersions, planned, methods, checks);
    }

    private Map<Long, ReviewMethod> methods(List<SelectedPractice> planned, List<BoundModelSlot> bound) {
        var byModels = new HashMap<List<BoundModelSlot>, ReviewMethod>();
        var methods = new HashMap<Long, ReviewMethod>();
        for (var plan : planned)
            methods.put(
                    plan.practice().id(),
                    byModels.computeIfAbsent(
                            plan.models().from(bound),
                            models ->
                                    new ReviewMethod(1, reviews.modelDigest(json.writeValueAsString(models)), models)));
        return methods;
    }

    /**
     * Whether the AI choice of the person who asks keeps every selected practice from a ready model. Only that person
     * reads the cause. For anyone else the practices are withheld as they are for a person who chose No AI, because the
     * choice is private (ADR 0125 decision 1).
     */
    private boolean refusedByOwnChoice(ReviewRequest request, List<SelectedPractice> planned, ItemCoverage covered) {
        var requester = request.requestedById();
        return requester != null
                && planned.stream()
                        .allMatch(plan -> covered.refusedFor(
                                        definition(plan.version()).about())
                                .contains(requester));
    }

    static ReviewRequestRejected ownAiChoiceRefusal() {
        var refusal = new ReviewRequestRejected(
                ReviewRequestRejected.Reason.MEMBER_AI_DECLINED,
                ReviewRefusal.OWN_AI_CHOICE,
                ReviewRequestReason.MEMBER_AI_DECLINED);
        refusal.getBody().setProperty("withheldReason", ReviewRequestReason.MEMBER_AI_DECLINED.name());
        return refusal;
    }

    /** Only the person who chose asks for a private review, so each cause has its own words. */
    private static ReviewRequestRejected requesterRefusal(RequesterAiRefusal refused) {
        return new ReviewRequestRejected(
                ReviewRequestRejected.Reason.MEMBER_AI_DECLINED,
                switch (refused) {
                    case NO_CHOICE -> ReviewRefusal.NO_AI_CHOICE;
                    case NO_AI -> ReviewRefusal.OWN_AI_CHOICE;
                    case NO_ALLOWED_MODEL -> ReviewRefusal.NO_ALLOWED_AI;
                },
                ReviewRequestReason.MEMBER_AI_DECLINED);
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
            PracticeModels models,
            ReviewKind kind,
            ItemSnapshot pinned,
            @Nullable ItemCoverage itemCoverage,
            @Nullable SourceKind checksSource,
            ItemChecks checks) {
        var definition = definition(version);
        // A scan reviews each listed file with a practice that names its files, and the item itself with any other.
        if (kind == ReviewKind.SCAN)
            return new SelectedPractice(
                    practice,
                    version,
                    models,
                    definition.scan() != null ? PracticeLevel.MEMBER : PracticeLevel.ITEM,
                    List.of(),
                    models.reason());
        var covered = Objects.requireNonNull(itemCoverage);
        // The writer's choice covers their work, also for a practice about somebody else or about nobody.
        if (!covered.refusedWriters().isEmpty())
            return new SelectedPractice(
                    practice, version, models, PracticeLevel.ITEM, List.of(), ReviewWithholdings.ROLE_UNAVAILABLE);
        var roles = definition.about() == null
                ? List.<Long>of()
                : covered.accounts().getOrDefault(definition.about(), List.of());
        String reason = definition.about() == null
                ? null
                : roles.isEmpty()
                        ? missingRoleReason(definition.about(), pinned)
                        : roles.size() > 1 ? ReviewWithholdings.ROLE_AMBIGUOUS : null;
        if (reason == null
                && !covered.admission()
                        .admits(
                                covered.repository(),
                                pinned.state().get("baseBranch"),
                                roles.size() == 1 ? roles.getFirst() : null,
                                hasBaseBranch(pinned.item().kind()))) reason = ReviewWithholdings.OUTSIDE_REVIEW_SCOPE;
        // Before the readiness reasons: a later event lifts those, and no event makes an unknown purpose known.
        if (reason == null) reason = models.reason();
        if (reason == null) reason = readiness(definition, checksSource, checks);
        return new SelectedPractice(practice, version, models, PracticeLevel.ITEM, roles, reason);
    }

    static boolean hasBaseBranch(ItemKind kind) {
        return kind.value().equals("scm.pull_request") || ReviewWriters.isReview(kind);
    }

    /**
     * Selection that leaves no practice to run and none to carry to a later edge starts no review. When a bot holds the
     * role or the work is out of scope, the event or the request is refused with that reason, so the work does not read
     * as not ready. Withholdings that a later edge lifts, such as pending checks, still record a review, whose withheld
     * practices that edge carries.
     */
    private static void refuseWorkThatNoPracticeReviews(List<SelectedPractice> planned) {
        var reasons = new HashSet<@Nullable String>();
        planned.forEach(plan -> reasons.add(plan.reason()));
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

    private static String missingRoleReason(AboutRole role, ItemSnapshot item) {
        boolean authoredWork = role == AboutRole.AUTHOR
                || (role == AboutRole.REVIEWER
                        && ReviewWriters.isReview(item.item().kind()));
        var holders =
                item.roles().stream().filter(holder -> holder.role() == role).toList();
        return authoredWork && !holders.isEmpty() && holders.stream().allMatch(RoleHolder::bot)
                ? role == AboutRole.REVIEWER ? ReviewWithholdings.BOT_REVIEWER : ReviewWithholdings.BOT_AUTHOR
                : ReviewWithholdings.ROLE_UNAVAILABLE;
    }

    /** What the practices of one run share, so that one read of the work is right for each of them. */
    private record Shared(
            long workflowId,
            @Nullable AboutRole about,
            @Nullable Long developerId,
            PracticeReads reads) {}

    /**
     * Decides which practices of a planned item review one run of a workflow package checks. A withheld practice is in
     * none, and neither is one whose version names no package. No run has two practices that name the same check: the
     * steps of a run have one place for each check, so the second practice gets a run of its own.
     *
     * @param workflows the package of each practice version that names one
     */
    static List<WorkflowInvocation> invocations(
            Collection<SelectedPractice> planned,
            Map<Long, PinnedWorkflow> workflows,
            Function<PracticeVersionFacts, PracticeDefinition> definitionOf) {
        var together = new LinkedHashMap<Map.Entry<Shared, Integer>, List<Long>>();
        var invocations = new ArrayList<WorkflowInvocation>();
        var named = new HashMap<Map.Entry<Shared, String>, Integer>();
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
                    int place = named.merge(Map.entry(shared, pinned.practiceKey()), 1, Integer::sum);
                    together.computeIfAbsent(Map.entry(shared, place), ignored -> new ArrayList<>())
                            .add(practiceId);
                });
        together.forEach((run, practiceIds) ->
                invocations.add(new WorkflowInvocation(run.getKey().workflowId(), practiceIds)));
        invocations.sort(Comparator.comparingLong(run -> run.practiceIds().getFirst()));
        return List.copyOf(invocations);
    }

    record SelectedPractice(
            PracticeFacts practice,
            PracticeVersionFacts version,
            PracticeModels models,
            PracticeLevel level,
            List<Long> roles,
            @Nullable String reason) {}

    /**
     * What every practice of one item review is checked against: who holds each role, and the review scope.
     *
     * @param accounts the eligible holders of each role whose AI choice allows a ready review model
     * @param refused the holders of each role whose AI choice keeps every ready review model from their work
     * @param refusedWriters {@link ReviewWriters#refusing} of the item
     */
    private record ItemCoverage(
            PracticeReviewCoverageService.Admission admission,
            @Nullable Long repository,
            Map<AboutRole, List<Long>> accounts,
            Map<AboutRole, List<Long>> refused,
            Set<Long> refusedWriters) {
        /** The people whose AI choice keeps a practice about {@code role} from the item. */
        Collection<Long> refusedFor(@Nullable AboutRole role) {
            if (!refusedWriters.isEmpty() || role == null) return refusedWriters;
            return refused.getOrDefault(role, List.of());
        }
    }

    private ItemCoverage itemCoverage(ReviewWorkspace workspace, ItemSnapshot pinned) {
        var admission = coverage.admission(workspace);
        var accounts = new EnumMap<AboutRole, List<Long>>(AboutRole.class);
        var refused = new EnumMap<AboutRole, List<Long>>(AboutRole.class);
        var excluded = new HashMap<Long, Boolean>();
        for (var role : AboutRole.values()) {
            var holders = pinned.roles().stream()
                    .filter(r -> r.human() && r.role() == role)
                    .map(r -> identities.resolveAccountId(
                            r.identity().providerId(),
                            r.identity().subject(),
                            r.identity().teamId()))
                    .flatMap(Optional::stream)
                    .distinct()
                    .sorted()
                    .toList();
            var refusedHolders = holders.stream()
                    .filter(account -> excluded.computeIfAbsent(
                            account,
                            id -> bindings.choiceExcludesReadyModel(workspace.id(), List.<@Nullable Long>of(id))))
                    .toList();
            refused.put(role, refusedHolders);
            accounts.put(
                    role,
                    holders.stream()
                            .filter(account -> !refusedHolders.contains(account))
                            .filter(admission.eligible()::contains)
                            .toList());
        }
        return new ItemCoverage(
                admission,
                coverage.repositoryItemId(workspace.id(), pinned.item().itemId()),
                accounts,
                refused,
                items.refusingWriters(pinned));
    }
}
