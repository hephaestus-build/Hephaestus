package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.WorkItems;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.StoredWorkReads;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.context.evidence.WorkDeclarations;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackContext;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackModeQuery;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackPlaces;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackPractices;
import de.tum.cit.aet.hephaestus.learning.contract.Practices;
import de.tum.cit.aet.hephaestus.learning.contract.PresentPractice;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackCheck;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackCheckFacts;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackCheckStage;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ServingAnswer;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ServingUse;
import de.tum.cit.aet.hephaestus.platform.egress.SilentModeQuery;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckValidity;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.NoLongerHolds;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.UnverifiableReason;
import de.tum.cit.aet.hephaestus.reviews.requests.ReviewScopeMode;
import de.tum.cit.aet.hephaestus.reviews.requests.WorkspaceReviewScope;
import de.tum.cit.aet.hephaestus.reviews.runs.FeedbackReviews;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckFreshness;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewSnapshot;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.StoppedPractices;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@ConditionalOnServerRole
public class FeedbackGate {
    private final FeedbackBasisRepository basis;
    private final WorkItems work;
    private final FeedbackCopyRepository copies;
    private final CheckRepository checks;
    private final Practices practices;
    private final FeedbackPractices feedbackPractices;
    private final CheckFreshness freshness;
    private final FeedbackReviews reviews;
    private final StoppedPractices stoppedPractices;
    private final FeedbackModeQuery feedbackModes;
    private final EvidenceAuthorization evidence;
    private final Removals removals;
    private final SilentModeQuery silentMode;
    private final StoredWorkReads sources;
    private final Clock clock;
    private final Members members;
    private final WorkDeclarations declarations;

    /**
     * The work that the feedback is for its developer. A copy on the work was asked for with the review. The practice
     * page and the conversation show it because the developer asks now.
     */
    private static Members.Work workFor(Feedback feedback, FeedbackReviews.SendFacts review, Instant now) {
        return new Members.Work(
                feedback.getWorkspaceId(),
                new Members.People(Set.of(feedback.getDeveloperId())),
                ServingUse.STARTED_REVIEW,
                feedback.getDestination() == FeedbackDestination.ON_WORK ? review.requestedAt() : now);
    }

    ScopedValue.Carrier prepare(long workspaceId, List<UUID> checksToRead) {
        return freshness.prepare(workspaceId, checksToRead);
    }

    @Transactional(readOnly = true)
    public FeedbackCheck evaluate(Feedback feedback, FeedbackCheckStage stage) {
        long workspaceId = feedback.getWorkspaceId();
        UUID feedbackId = feedback.getId();
        var edges = basis.findByWorkspaceIdAndFeedbackIdOrderByOrdinalAscIdAsc(workspaceId, feedbackId);
        var support = checks.findByWorkspaceIdAndIdIn(
                workspaceId,
                edges.stream().map(TextSource::getCheckId).distinct().toList());
        return evaluate(
                feedback,
                stage,
                support,
                edges.stream().map(TextSource::getCheckId).distinct().count(),
                basis.isIncorrect(workspaceId, feedbackId),
                copies.hasWriteFence(workspaceId, feedbackId),
                freshness.sourceValidity(workspaceId, support),
                new GateReads(workspaceId));
    }

    /**
     * {@link #evaluate} for the pieces of one workspace, keyed by feedback id in their order. Every piece gets the
     * answer it gets on its own; the pieces' bases, checks, reviews, evidence and feedback modes load once for all of
     * them, and pieces that share a recipient, a practice or a work item share its lookups.
     */
    @Transactional(readOnly = true)
    public Map<UUID, FeedbackCheck> evaluateAll(
            long workspaceId, Collection<Feedback> pieces, FeedbackCheckStage stage) {
        var owned = pieces.stream()
                .filter(piece -> piece.getWorkspaceId() == workspaceId)
                .toList();
        if (owned.isEmpty()) return Map.of();
        var ids = owned.stream().map(Feedback::getId).toList();
        Map<UUID, List<UUID>> checkIds = new HashMap<>();
        basis.findByWorkspaceIdAndFeedbackIdInOrderByOrdinalAsc(workspaceId, ids)
                .forEach(edge -> checkIds.computeIfAbsent(edge.getFeedbackId(), ignored -> new ArrayList<>())
                        .add(edge.getCheckId()));
        var rowById = checks
                .findByWorkspaceIdAndIdIn(
                        workspaceId,
                        checkIds.values().stream()
                                .flatMap(List::stream)
                                .distinct()
                                .toList())
                .stream()
                .collect(Collectors.toMap(ReviewCheck::getId, Function.identity()));
        var incorrect = Set.copyOf(basis.incorrectFeedbackIds(workspaceId, ids));
        var fenced = Set.copyOf(copies.writeFencedFeedbackIds(workspaceId, ids.toArray(UUID[]::new)));
        var reads = new GateReads(workspaceId);
        reads.prefetch(owned, rowById.values());
        var sourceStates = freshness.sourceValidity(workspaceId, rowById.values());
        Map<UUID, FeedbackCheck> checks = new LinkedHashMap<>();
        for (var piece : owned) {
            var distinct = checkIds.getOrDefault(piece.getId(), List.of()).stream()
                    .distinct()
                    .toList();
            var support =
                    distinct.stream().map(rowById::get).filter(Objects::nonNull).toList();
            checks.put(
                    piece.getId(),
                    evaluate(
                            piece,
                            stage,
                            support,
                            distinct.size(),
                            incorrect.contains(piece.getId()),
                            fenced.contains(piece.getId()),
                            sourceStates,
                            reads));
        }
        return checks;
    }

    private static Feedback candidate(ReviewSnapshot review, long developerId, FeedbackDestination destination) {
        return Feedback.builder()
                .id(review.id())
                .workspaceId(review.workspaceId())
                .reviewId(review.id())
                .developerId(developerId)
                .destination(destination)
                .itemId(
                        destination == FeedbackDestination.PRACTICE_PAGE
                                ? null
                                : review.item().itemId())
                .build();
    }

    /**
     * Holds what decides whether a text on the work may reach its developer until the caller's transaction ends, so
     * that the next check still holds at the commit. False when somebody changes it now: ask again later.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean holdForWork(ReviewSnapshot review, long developerId) {
        var feedback = candidate(review, developerId, FeedbackDestination.ON_WORK);
        return reviews.sendFacts(feedback.getWorkspaceId(), List.of(feedback.getReviewId())).stream()
                .map(facts -> members.mayServeHeld(workFor(feedback, facts, clock.instant())))
                .noneMatch(new ServingAnswer.Wait(ServingAnswer.WaitReason.BUSY)::equals);
    }

    @Transactional(readOnly = true)
    public FeedbackCheck evaluateComposition(
            ReviewSnapshot review, long developerId, List<ReviewCheck> support, FeedbackDestination destination) {
        var candidate = candidate(review, developerId, destination);
        var ids = support.stream().map(ReviewCheck::getId).distinct().toList();
        return evaluate(
                candidate,
                FeedbackCheckStage.COMPOSITION,
                support,
                ids.size(),
                !ids.isEmpty() && basis.hasIncorrectChecks(review.workspaceId(), ids),
                false,
                freshness.sourceValidity(review.workspaceId(), support),
                new GateReads(review.workspaceId()));
    }

    private FeedbackCheck evaluate(
            Feedback feedback,
            FeedbackCheckStage stage,
            List<ReviewCheck> support,
            long expectedChecks,
            boolean incorrect,
            boolean hasWriteFence,
            Map<UUID, CheckValidity> sourceStates,
            GateReads reads) {
        var review = reads.review(feedback.getReviewId());
        var policy = reads.policy(feedback.getDeveloperId());
        var answer = review.isEmpty() ? null : reads.answer(feedback, review.get());
        var stop = answer == null ? null : MaySpeak.answerRefusal(answer, feedback.getDestination());
        // The answer names only the strongest reason, so the facts also read what a stronger one hides.
        boolean inScope = policy.isPresent()
                && !policy.get().getDeparted()
                && stop != FeedbackStopReason.OUTSIDE_CURRENT_SCOPE
                && WorkspaceReviewScope.admitsPerson(
                        policy.get().getPeopleScope(), policy.get().getSelected())
                // The usual scope covers every repository, so it needs no read of the work.
                && (policy.get().getRepositoryScope() == ReviewScopeMode.ALL
                        || reads.admitsWork(feedback.getReviewId()));
        boolean authorized = !support.isEmpty()
                && support.stream()
                        .allMatch(check -> Objects.equals(check.getAboutAccountId(), feedback.getDeveloperId()))
                && support.stream().map(ReviewCheck::getId).distinct().count() == expectedChecks
                && reads.deliverable(support, feedback.getDestination());
        var basis = reads.basis(support, sourceStates);
        boolean modelAllowed = policy.isPresent() && !policy.get().getRefusesAi() && stop != FeedbackStopReason.NO_AI;
        // Comments on your work stops only the copy on the work. The practice page and the conversation reach the
        // developer alone, so they arrive whatever the toggle says.
        boolean onWork = feedback.getDestination() == FeedbackDestination.ON_WORK;
        boolean deliveryEnabled = policy.isPresent()
                && (!onWork || policy.get().getDeliveryEnabled())
                && !reads.accountSuppressed(feedback.getDeveloperId());
        // The number rises only when an admin turns shared conversations off, so turning them on releases no comment
        // from
        // before. The practice page is no conversation, so the switch does not reach it.
        long admitted = review.map(FeedbackReviews.SendFacts::rolloutRevision).orElse(0L);
        long evaluated =
                policy.map(FeedbackBasisRepository.PolicyRow::getSharedTimesOff).orElse(0L);
        var facts = new FeedbackCheckFacts(
                admitted,
                evaluated,
                inScope,
                authorized,
                modelAllowed,
                deliveryEnabled,
                incorrect,
                basis.current(),
                true,
                hasWriteFence);
        var work = work(feedback, reads);
        var refusal = MaySpeak.refusal(
                new MaySpeak.Facts(
                        feedback.getDestination(),
                        review.isEmpty() || answer == null
                                ? null
                                : new MaySpeak.Review(
                                        review.get().status(), review.get().origin(), answer),
                        policy.isPresent(),
                        onWork && admitted != evaluated,
                        inScope,
                        deliveryEnabled,
                        incorrect,
                        basis,
                        work,
                        authorized,
                        onWork && policy.isPresent() && !policy.get().getSharedOn()),
                fact -> isTrue(fact, feedback, support, work, reads));
        if (refusal == FeedbackStopReason.UNCORROBORATED
                && support.stream()
                        .map(row -> sourceStates.get(row.getId()))
                        .anyMatch(state -> state instanceof CheckValidity.Unverifiable missing
                                && missing.reason() == UnverifiableReason.RECORD_MISSING))
            refusal = FeedbackStopReason.EVIDENCE_NOT_PERMITTED;
        return new FeedbackCheck(stage, refusal == null, refusal, clock.instant(), facts);
    }

    private boolean isTrue(
            MaySpeak.LateFact fact,
            Feedback feedback,
            List<ReviewCheck> support,
            MaySpeak.@Nullable Work work,
            GateReads reads) {
        var destination = feedback.getDestination();
        return switch (fact) {
            case WORKSPACE_OFF -> reads.workspaceDisabled();
            case PERSON_REMOVED -> reads.accountSuppressed(feedback.getDeveloperId());
            case PRACTICE_STOPPED -> reads.stopped(feedback, reads.practiceIds(support));
            case PRACTICE_OFF -> reads.places(support).stream().anyMatch(places -> places.mode() == FeedbackMode.OFF);
            // Every supporting practice must allow the destination, also after Request review (ADR 0137 decision 9).
            case PRACTICE_ON_REQUEST ->
                !reads.places(support).stream()
                        .allMatch(places -> FeedbackPlaces.of(places.mode()).allowsUnasked(destination));
            case WORK_COPY_OFF -> !reads.places(support).stream().allMatch(places -> places.allowsUnasked(destination));
            case WORK_REFUSED_FOR_NOW -> support.stream().anyMatch(check -> reads.refusedForNow(check.getItemId()));
            case WORK_STATE_NOT_ACCEPTED ->
                work instanceof MaySpeak.Work.Read(var state) && !acceptedState(support, state, reads);
            case SILENT_MODE -> silentMode.isSilentModeEngaged();
        };
    }

    public boolean off(Feedback feedback) {
        return modes(practiceIds(feedback), feedback.getWorkspaceId()).contains(FeedbackMode.OFF);
    }

    private List<Long> practiceIds(Feedback feedback) {
        var support = checks.findByWorkspaceIdAndIdIn(
                feedback.getWorkspaceId(),
                basis
                        .findByWorkspaceIdAndFeedbackIdOrderByOrdinalAscIdAsc(
                                feedback.getWorkspaceId(), feedback.getId())
                        .stream()
                        .map(TextSource::getCheckId)
                        .distinct()
                        .toList());
        return support.stream().map(ReviewCheck::getPracticeId).toList();
    }

    public FeedbackMode mode(ReviewCheck check) {
        return modes(List.of(check.getPracticeId()), check.getWorkspaceId()).getFirst();
    }

    private List<FeedbackMode> modes(List<Long> practiceIds, long workspaceId) {
        var modes = feedbackModes.effectiveModes(workspaceId, practiceIds);
        return practiceIds.stream()
                .map(practiceId -> modes.getOrDefault(practiceId, FeedbackMode.OFF))
                .toList();
    }

    /** The work as it is now, or why it cannot be read: removed, no longer visible, or without consent. */
    private MaySpeak.Work currentWork(long workspaceId, long itemId) {
        var rows = work.items(workspaceId, Set.of(itemId));
        if (rows.size() != 1 || rows.getFirst().removedAt() != null)
            return new MaySpeak.Work.Unavailable(FeedbackStopReason.ITEM_GONE);
        var ref = ref(workspaceId, rows.getFirst());
        var matching = sources.pins(ref);
        if (matching.isEmpty()) return new MaySpeak.Work.Unavailable(FeedbackStopReason.ITEM_NOT_VISIBLE);
        try {
            return new MaySpeak.Work.Read(matching.orElseThrow().pin(ref, null).state());
        } catch (ItemCaptureException unavailable) {
            return switch (unavailable.code()) {
                case ITEM_REMOVED -> new MaySpeak.Work.Unavailable(FeedbackStopReason.ITEM_GONE);
                // Work whose source is not ready, such as a Slack thread whose words are not stored yet, cannot be
                // seen now. Only this piece is held, so the other pieces of a batch still get their checks.
                case ITEM_NOT_VISIBLE, SOURCE_NOT_READY ->
                    new MaySpeak.Work.Unavailable(FeedbackStopReason.ITEM_NOT_VISIBLE);
                case CONSENT_WITHHELD -> new MaySpeak.Work.Unavailable(FeedbackStopReason.CONSENT_WITHHELD);
                default -> throw unavailable;
            };
        }
    }

    /** The version of the work that a text about it now would name. Empty when Hephaestus cannot read the work. */
    @Transactional(readOnly = true)
    public Optional<ItemVersion> version(long workspaceId, long itemId) {
        var row = work.items(workspaceId, Set.of(itemId)).stream()
                .filter(item -> item.removedAt() == null)
                .findFirst()
                .orElse(null);
        if (row == null) return Optional.empty();
        var ref = ref(workspaceId, row);
        var source = sources.pins(ref);
        try {
            return source.map(one ->
                    one.currentVersion(ref).orElseGet(() -> one.pin(ref, null).version()));
        } catch (ItemCaptureException unavailable) {
            return Optional.empty();
        }
    }

    /** Whether the tool refuses this server's access to the work for now. That is no missing evidence. */
    private boolean refusedForNow(long workspaceId, long itemId) {
        return work.items(workspaceId, Set.of(itemId)).stream()
                .map(row -> ref(workspaceId, row))
                .anyMatch(ref -> sources.pins(ref)
                        .filter(read -> read.refusedForNow(ref))
                        .isPresent());
    }

    private static ItemRef ref(long workspaceId, WorkItems.Stored row) {
        return new ItemRef(workspaceId, row.id(), new ItemKind(row.kind()), row.connectionId());
    }

    /** The work that feedback on the work names, or null for feedback that names none or that only its developer sees. */
    private static MaySpeak.@Nullable Work work(Feedback feedback, GateReads reads) {
        Long itemId = feedback.getItemId();
        return feedback.getDestination() != FeedbackDestination.ON_WORK || itemId == null ? null : reads.work(itemId);
    }

    private static boolean acceptedState(List<ReviewCheck> support, Map<String, String> state, GateReads reads) {
        for (var check : support) {
            if (check.getPracticeVersionId() == null) return false;
            var version = reads.version(check.getPracticeVersionId());
            if (version.isEmpty()) return false;
            var required = version.get().requiredState();
            if (required == null) return false;
            for (var condition : required.entrySet()) {
                String value = state.get(condition.getKey());
                if (value == null || !condition.getValue().contains(value)) return false;
            }
        }
        return true;
    }

    /**
     * The lookups of one gate read. Pieces of one recipient ask the same questions: the same policy, the same
     * practices and versions, the same work. Each answer is read once per read and dropped with it, so a later read
     * never sees a stale one.
     */
    private final class GateReads {
        private final long workspaceId;
        private final Map<UUID, Optional<FeedbackReviews.SendFacts>> reviewsById = new HashMap<>();
        private final Map<Long, Optional<FeedbackBasisRepository.PolicyRow>> policies = new HashMap<>();
        private final Map<Members.Work, ServingAnswer> answers = new HashMap<>();
        private final Instant now = clock.instant();
        private final Map<Long, Boolean> suppressed = new HashMap<>();
        private final Map<Long, Optional<FeedbackContext>> versionsById = new HashMap<>();
        private final Map<Long, Optional<PresentPractice>> practicesById = new HashMap<>();
        private final Map<Long, MaySpeak.Work> works = new HashMap<>();
        private final Map<Long, Boolean> refusals = new HashMap<>();
        private final Map<UUID, Set<Long>> stoppedByReview = new HashMap<>();
        private final Map<UUID, Boolean> scoped = new HashMap<>();
        private final Map<Long, FeedbackPlaces> placesByPractice = new HashMap<>();
        // Filled by prefetch for a batch; a single evaluation asks the evidence check for its own support.
        private @Nullable Set<UUID> deliverable;
        private @Nullable Map<Long, WorkDeclarations.Declaration> selected;

        GateReads(long workspaceId) {
            this.workspaceId = workspaceId;
        }

        void prefetch(List<Feedback> pieces, Collection<ReviewCheck> support) {
            reviews.sendFacts(
                            workspaceId,
                            pieces.stream()
                                    .map(Feedback::getReviewId)
                                    .distinct()
                                    .toList())
                    .forEach(review -> reviewsById.put(review.reviewId(), Optional.of(review)));
            pieces.forEach(piece -> reviewsById.putIfAbsent(piece.getReviewId(), Optional.empty()));
            var waiting = pieces.stream()
                    .filter(piece -> piece.getDeliveredAt() == null)
                    .map(Feedback::getReviewId)
                    .collect(Collectors.toSet());
            if (!waiting.isEmpty()) stoppedByReview.putAll(stoppedPractices.ofReviews(workspaceId, waiting));
            selected = declarations.selected(
                    workspaceId, support.stream().map(ReviewCheck::getItemId).collect(Collectors.toSet()));
            deliverable = support.isEmpty()
                    ? Set.of()
                    : evidence.permitsForNewDelivery(workspaceId, support, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY);
            var ids = Set.copyOf(practiceIds(support));
            var pins = support.stream()
                    .map(ReviewCheck::getPracticeVersionId)
                    .filter(Objects::nonNull)
                    .collect(Collectors.toSet());
            var present = practices.practices(workspaceId, ids);
            var checked = feedbackPractices.feedbackContext(workspaceId, pins);
            ids.forEach(id -> practicesById.put(id, Optional.ofNullable(present.get(id))));
            pins.forEach(id -> versionsById.put(id, Optional.ofNullable(checked.get(id))));
            places(List.copyOf(support));
        }

        Optional<FeedbackReviews.SendFacts> review(UUID id) {
            return reviewsById.computeIfAbsent(
                    id,
                    key -> reviews.sendFacts(workspaceId, List.of(key)).stream().findFirst());
        }

        Optional<FeedbackBasisRepository.PolicyRow> policy(long developerId) {
            return policies.computeIfAbsent(developerId, key -> basis.policy(workspaceId, key));
        }

        ServingAnswer answer(Feedback feedback, FeedbackReviews.SendFacts review) {
            return answers.computeIfAbsent(workFor(feedback, review, now), members::mayServe);
        }

        /** Whether the workspace lets no feedback through, whoever it is for. */
        boolean workspaceDisabled() {
            var forNobody = new Members.Work(workspaceId, new Members.Nobody(), ServingUse.STARTED_REVIEW, now);
            return !(answers.computeIfAbsent(forNobody, members::mayServe) instanceof ServingAnswer.Go);
        }

        boolean accountSuppressed(long developerId) {
            return suppressed.computeIfAbsent(
                    developerId, key -> removals.removedAccounts(Set.of(key)).contains(key));
        }

        boolean deliverable(List<ReviewCheck> support, FeedbackDestination destination) {
            var active = selected;
            var offered = active == null
                    ? declarations.selected(
                            workspaceId,
                            support.stream().map(ReviewCheck::getItemId).collect(Collectors.toSet()))
                    : active;
            for (var check : support) {
                var declaration = offered.get(check.getItemId());
                if (declaration == null) return false;
                boolean available = switch (destination) {
                    case ON_WORK -> declarations.commentsOn(declaration.kind());
                    case PRACTICE_PAGE -> declaration.destinations().contains(CopyCapability.PRACTICE_PAGE);
                    case CONVERSATION -> declaration.destinations().contains(CopyCapability.CONVERSATION);
                };
                if (!available) return false;
            }
            var known = deliverable;
            if (known == null)
                return evidence.permitsForNewDelivery(workspaceId, support, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY)
                                .size()
                        == support.size();
            return support.stream().allMatch(check -> known.contains(check.getId()));
        }

        Optional<FeedbackContext> version(long id) {
            return versionsById.computeIfAbsent(
                    id,
                    key -> Optional.ofNullable(feedbackPractices
                            .feedbackContext(workspaceId, Set.of(key))
                            .get(key)));
        }

        MaySpeak.Work work(long itemId) {
            return works.computeIfAbsent(itemId, key -> currentWork(workspaceId, key));
        }

        boolean refusedForNow(long itemId) {
            return refusals.computeIfAbsent(itemId, key -> FeedbackGate.this.refusedForNow(workspaceId, key));
        }

        boolean admitsWork(UUID reviewId) {
            return scoped.computeIfAbsent(reviewId, key -> reviews.admitsWork(workspaceId, key));
        }

        private MaySpeak.Basis basis(List<ReviewCheck> support, Map<UUID, CheckValidity> sources) {
            boolean stale = false;
            boolean unverifiable = false;
            boolean workChanged = false;
            boolean practiceChanged = false;
            for (var check : support) {
                Long pin = check.getPracticeVersionId();
                // Historical or unpinned checks cannot support delivery, even if the source is readable.
                if (pin == null) {
                    stale = true;
                    continue;
                }
                var version = version(pin);
                var practice = practicesById.computeIfAbsent(
                        check.getPracticeId(),
                        key -> Optional.ofNullable(
                                practices.practices(workspaceId, Set.of(key)).get(key)));
                if (version.isEmpty() || practice.isEmpty() || !practice.get().inUse()) {
                    stale = true;
                    continue;
                }
                var validity = CheckValidity.decide(
                        Objects.requireNonNull(sources.get(check.getId())),
                        version.get().meaningKey(),
                        practice.get().current().meaningKey());
                switch (validity) {
                    case CheckValidity.Current _ -> {}
                    case CheckValidity.Unverifiable _ -> unverifiable = true;
                    case CheckValidity.Old old -> {
                        stale = true;
                        workChanged |= old.reason() == NoLongerHolds.WORK_CHANGED;
                        practiceChanged |= old.practiceChanged();
                    }
                }
            }
            return new MaySpeak.Basis(stale, workChanged, practiceChanged, unverifiable);
        }

        /**
         * Whether an admin stopped one of the practices, or, for feedback that its person did not get yet, did so
         * after its review was asked for. Such feedback stays unsent after the resume.
         */
        boolean stopped(Feedback feedback, List<Long> practiceIds) {
            if (placesOf(practiceIds).stream().anyMatch(FeedbackPlaces::stopped)) return true;
            if (feedback.getDeliveredAt() != null) return false;
            var stopped = stoppedByReview.computeIfAbsent(
                    feedback.getReviewId(), key -> stoppedPractices.ofReview(workspaceId, key));
            return !stopped.isEmpty() && practiceIds.stream().anyMatch(stopped::contains);
        }

        List<Long> practiceIds(Collection<ReviewCheck> support) {
            return support.stream().map(ReviewCheck::getPracticeId).toList();
        }

        List<FeedbackPlaces> places(List<ReviewCheck> support) {
            return placesOf(practiceIds(support));
        }

        private List<FeedbackPlaces> placesOf(List<Long> practiceIds) {
            var missing = practiceIds.stream()
                    .filter(practiceId -> !placesByPractice.containsKey(practiceId))
                    .distinct()
                    .toList();
            if (!missing.isEmpty()) {
                var effective = feedbackModes.effectivePlaces(workspaceId, missing);
                missing.forEach(practiceId -> placesByPractice.put(
                        practiceId, effective.getOrDefault(practiceId, FeedbackPlaces.of(FeedbackMode.OFF))));
            }
            return practiceIds.stream()
                    .map(id -> Objects.requireNonNull(placesByPractice.get(id)))
                    .toList();
        }
    }
}
