package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheck;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheckFacts;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheckStage;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.platform.egress.SilentModeQuery;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackContext;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackModeQuery;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackPlaces;
import de.tum.cit.aet.hephaestus.practices.contract.Practices;
import de.tum.cit.aet.hephaestus.practices.contract.PresentPractice;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.ResultFreshness;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.FeedbackReviews;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.spi.PracticeDeliveryStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEndReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultValidity;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.StoppedPractices;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.work.spi.ItemSource;
import de.tum.cit.aet.hephaestus.workspaces.settings.ReviewScopeMode;
import de.tum.cit.aet.hephaestus.workspaces.settings.WorkspaceReviewScope;
import de.tum.cit.aet.hephaestus.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingUse;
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
    private final FeedbackCopyRepository copies;
    private final ResultRepository results;
    private final Practices practices;
    private final ResultFreshness freshness;
    private final FeedbackReviews reviews;
    private final StoppedPractices stoppedPractices;
    private final FeedbackModeQuery feedbackModes;
    private final EvidenceAuthorization evidence;
    private final Removals removals;
    private final SilentModeQuery silentMode;
    private final List<ItemSource> sources;
    private final Clock clock;
    private final Members members;

    /**
     * Brings this server's copy of the sources behind one piece up to date with the provider, so that the locked check
     * at send does not answer from a mirror that another server filled or that this one evicted. It may call the
     * provider, so it runs with no transaction.
     */
    public void syncSources(long workspaceId, UUID feedbackId) {
        var support = results.findByWorkspaceIdAndIdIn(
                workspaceId,
                basis.findByWorkspaceIdAndFeedbackIdOrderByOrdinalAscIdAsc(workspaceId, feedbackId).stream()
                        .map(FeedbackBasis::getResultId)
                        .distinct()
                        .toList());
        freshness.sync(workspaceId, support);
    }

    /**
     * Holds what decides whether the feedback may reach its developer until the caller's transaction ends, so that the
     * next {@link #evaluate} still holds at the commit. False when somebody changes it now: ask again later.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean hold(Feedback feedback) {
        return reviews.sendFacts(feedback.getWorkspaceId(), List.of(feedback.getReviewId())).stream()
                .map(review -> members.mayServeHeld(workFor(feedback, review, clock.instant())))
                .noneMatch(new ServingAnswer.Wait(ServingAnswer.WaitReason.BUSY)::equals);
    }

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

    /**
     * What stops the feedback for its developer, or null when it may go on. Feedback that only its developer sees stays
     * with them until they choose No AI: it needs no choice, because no model reads it again.
     */
    private static @Nullable FeedbackStopReason stopReason(ServingAnswer answer, FeedbackDestination destination) {
        return switch (answer) {
            case ServingAnswer.Go _ -> null;
            case ServingAnswer.Wait(var reason) ->
                switch (reason) {
                    case PAUSED, CLOSING -> FeedbackStopReason.WORKSPACE_DISABLED;
                    // Only a held question answers this, and its caller asks again.
                    case BUSY -> null;
                };
            case ServingAnswer.Ended(var reason) ->
                switch (reason) {
                    case WORKSPACE_GONE, SWITCHED_OFF -> FeedbackStopReason.WORKSPACE_DISABLED;
                    case PERSON_GONE, NOT_ACTIVE -> FeedbackStopReason.RECIPIENT_UNAVAILABLE;
                    case NOT_A_MEMBER, NOT_IN_THE_TEAM, LEFT_SINCE, NOT_REVIEWED ->
                        FeedbackStopReason.OUTSIDE_CURRENT_SCOPE;
                    case TEAM_AI_OFF -> FeedbackStopReason.NO_AI;
                };
            case ServingAnswer.PrivateEnd end ->
                end.reason() == ServingAnswer.PrivateReason.NO_AI || destination == FeedbackDestination.ON_WORK
                        ? FeedbackStopReason.NO_AI
                        : null;
        };
    }

    @Transactional(readOnly = true)
    public FeedbackCheck evaluate(Feedback feedback, FeedbackCheckStage stage) {
        long workspaceId = feedback.getWorkspaceId();
        UUID feedbackId = feedback.getId();
        var edges = basis.findByWorkspaceIdAndFeedbackIdOrderByOrdinalAscIdAsc(workspaceId, feedbackId);
        var support = results.findByWorkspaceIdAndIdIn(
                workspaceId,
                edges.stream().map(FeedbackBasis::getResultId).distinct().toList());
        return evaluate(
                feedback,
                stage,
                support,
                edges.stream().map(FeedbackBasis::getResultId).distinct().count(),
                basis.isIncorrect(workspaceId, feedbackId),
                copies.hasWriteFence(workspaceId, feedbackId),
                freshness.sourceValidity(workspaceId, support),
                new GateReads(workspaceId));
    }

    /**
     * {@link #evaluate} for the pieces of one workspace, keyed by feedback id in their order. Every piece gets the
     * answer it gets on its own; the pieces' bases, results, reviews, evidence and feedback modes load once for all of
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
        Map<UUID, List<UUID>> resultIds = new HashMap<>();
        basis.findByWorkspaceIdAndFeedbackIdInOrderByOrdinalAsc(workspaceId, ids)
                .forEach(edge -> resultIds
                        .computeIfAbsent(edge.getFeedbackId(), ignored -> new ArrayList<>())
                        .add(edge.getResultId()));
        var rowById = results
                .findByWorkspaceIdAndIdIn(
                        workspaceId,
                        resultIds.values().stream()
                                .flatMap(List::stream)
                                .distinct()
                                .toList())
                .stream()
                .collect(Collectors.toMap(Result::getId, Function.identity()));
        var incorrect = Set.copyOf(basis.incorrectFeedbackIds(workspaceId, ids));
        var fenced = Set.copyOf(copies.writeFencedFeedbackIds(workspaceId, ids.toArray(UUID[]::new)));
        var reads = new GateReads(workspaceId);
        reads.prefetch(owned, rowById.values());
        var sourceStates = freshness.sourceValidity(workspaceId, rowById.values());
        Map<UUID, FeedbackCheck> checks = new LinkedHashMap<>();
        for (var piece : owned) {
            var distinct = resultIds.getOrDefault(piece.getId(), List.of()).stream()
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

    @Transactional(readOnly = true)
    public FeedbackCheck evaluateComposition(
            ReviewSnapshot review, long developerId, List<Result> support, FeedbackDestination destination) {
        var candidate = Feedback.builder()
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
        var ids = support.stream().map(Result::getId).distinct().toList();
        return evaluate(
                candidate,
                FeedbackCheckStage.COMPOSITION,
                support,
                ids.size(),
                !ids.isEmpty() && basis.hasIncorrectResults(review.workspaceId(), ids),
                false,
                freshness.sourceValidity(review.workspaceId(), support),
                new GateReads(review.workspaceId()));
    }

    private FeedbackCheck evaluate(
            Feedback feedback,
            FeedbackCheckStage stage,
            List<Result> support,
            long expectedResults,
            boolean incorrect,
            boolean hasWriteFence,
            Map<UUID, ResultValidity> sourceStates,
            GateReads reads) {
        var review = reads.review(feedback.getReviewId());
        var policy = reads.policy(feedback.getDeveloperId());
        var answer = review.isEmpty() ? null : reads.answer(feedback, review.get());
        var stop = answer == null ? null : stopReason(answer, feedback.getDestination());
        // The answer names only the strongest reason, so the facts also read what a stronger one hides.
        boolean inScope = policy.isPresent()
                && policy.get().getLeftAt() == null
                && stop != FeedbackStopReason.OUTSIDE_CURRENT_SCOPE
                && WorkspaceReviewScope.admitsPerson(
                        policy.get().getPeopleScope(), policy.get().getSelected())
                // The usual scope covers every repository, so it needs no read of the work.
                && (policy.get().getRepositoryScope() == ReviewScopeMode.ALL
                        || reads.admitsWork(feedback.getReviewId()));
        boolean authorized = !support.isEmpty()
                && support.stream()
                        .allMatch(result -> Objects.equals(result.getDeveloperId(), feedback.getDeveloperId()))
                && support.stream().map(Result::getId).distinct().count() == expectedResults
                && reads.deliverable(support);
        var versionRefusal = reads.versionRefusal(support, sourceStates);
        boolean current = versionRefusal == null;
        boolean modelAllowed = policy.isPresent() && !policy.get().getRefusesAi() && stop != FeedbackStopReason.NO_AI;
        // Comments on your work stops only the copy on the work. The practice page and the conversation reach the
        // developer alone, so they arrive whatever the toggle says.
        boolean deliveryEnabled = policy.isPresent()
                && (feedback.getDestination() != FeedbackDestination.ON_WORK
                        || policy.get().getDeliveryEnabled())
                && !reads.accountSuppressed(feedback.getDeveloperId());
        // The revision rises only when an admin pauses sending, so a resume releases no feedback from before the pause.
        long admitted = review.map(FeedbackReviews.SendFacts::rolloutRevision).orElse(0L);
        long evaluated =
                policy.map(FeedbackBasisRepository.PolicyRow::getPauseCount).orElse(0L);
        var facts = new FeedbackCheckFacts(
                admitted,
                evaluated,
                inScope,
                authorized,
                modelAllowed,
                deliveryEnabled,
                incorrect,
                current,
                true,
                hasWriteFence);
        var workState = workStateRefusal(feedback, support, reads);
        var unreadableWork = unreadableWork(feedback, reads);
        FeedbackStopReason refusal = null;
        if (review.isEmpty() || review.get().status() == ReviewStatus.CANCELLED)
            refusal = FeedbackStopReason.REVIEW_CANCELLED;
        else if (review.get().origin() == ReviewOrigin.BACKFILL) refusal = FeedbackStopReason.BACKFILL_QUIET;
        // First, so that a workspace that delivers nothing gives one reason for everybody.
        else if (policy.isEmpty() || (!(answer instanceof ServingAnswer.Go) && reads.workspaceDisabled()))
            refusal = FeedbackStopReason.WORKSPACE_DISABLED;
        else if (admitted != evaluated) refusal = FeedbackStopReason.WORKSPACE_DELIVERY_PAUSED;
        else if (!inScope) refusal = FeedbackStopReason.OUTSIDE_CURRENT_SCOPE;
        else if (reads.accountSuppressed(feedback.getDeveloperId())) refusal = FeedbackStopReason.PERSON_SUPPRESSED;
        else if (stop != null) refusal = stop;
        else if (!deliveryEnabled) refusal = FeedbackStopReason.DELIVERY_OFF;
        // Before the mode, which a stopped practice keeps: its resume opens the same places again.
        else if (reads.stopped(feedback, reads.practiceIds(support))) refusal = FeedbackStopReason.PRACTICE_STOPPED;
        else if (reads.places(support).stream().anyMatch(place -> place.mode() == FeedbackMode.OFF))
            refusal = FeedbackStopReason.FEEDBACK_OFF;
        // Every supporting practice must allow the destination, also after Request review (ADR 0137 decision 9).
        else if (!reads.places(support).stream()
                .allMatch(places -> FeedbackPlaces.of(places.mode()).allowsUnasked(feedback.getDestination())))
            refusal = FeedbackStopReason.FEEDBACK_ON_REQUEST;
        // A turned-off work copy is its own reason, so it is never read as missing evidence or as On request.
        else if (!reads.places(support).stream().allMatch(places -> places.allowsUnasked(feedback.getDestination())))
            refusal = FeedbackStopReason.WORK_COPY_OFF;
        else if (incorrect) refusal = FeedbackStopReason.RESULT_MARKED_INCORRECT;
        // Work that cannot be read cannot prove its sources either: say why, never that it changed or lacks evidence.
        else if (unreadableWork != null) refusal = unreadableWork;
        else if (versionRefusal != null)
            refusal = versionRefusal == FeedbackStopReason.UNCORROBORATED
                            && support.stream().anyMatch(result -> reads.refusedForNow(result.getItemId()))
                    ? FeedbackStopReason.ITEM_NOT_VISIBLE
                    : versionRefusal;
        else if (workState != null) refusal = workState;
        else if (!authorized) refusal = FeedbackStopReason.EVIDENCE_NOT_PERMITTED;
        else if (policy.get().getDeliveryStatus() == PracticeDeliveryStatus.PAUSED)
            refusal = FeedbackStopReason.WORKSPACE_DELIVERY_PAUSED;
        else if (feedback.getDestination() == FeedbackDestination.ON_WORK && silentMode.isSilentModeEngaged())
            refusal = FeedbackStopReason.INSTANCE_SILENCED;
        return new FeedbackCheck(stage, refusal == null, refusal, clock.instant(), facts);
    }

    public boolean off(Feedback feedback) {
        return modes(practiceIds(feedback), feedback.getWorkspaceId()).contains(FeedbackMode.OFF);
    }

    /**
     * Whether an admin stopped one of the feedback's practices after its review was asked for, also when it was
     * resumed since. {@link #evaluate} lets feedback with a posted copy through after the resume, so that this copy
     * can be corrected. A copy that was never posted asks here before its write.
     */
    @Transactional(readOnly = true)
    public boolean stoppedSinceReview(Feedback feedback) {
        var stopped = stoppedPractices.ofReview(feedback.getWorkspaceId(), feedback.getReviewId());
        return !stopped.isEmpty() && practiceIds(feedback).stream().anyMatch(stopped::contains);
    }

    private List<Long> practiceIds(Feedback feedback) {
        var support = results.findByWorkspaceIdAndIdIn(
                feedback.getWorkspaceId(),
                basis
                        .findByWorkspaceIdAndFeedbackIdOrderByOrdinalAscIdAsc(
                                feedback.getWorkspaceId(), feedback.getId())
                        .stream()
                        .map(FeedbackBasis::getResultId)
                        .distinct()
                        .toList());
        return support.stream().map(Result::getPracticeId).toList();
    }

    public FeedbackMode mode(Result result) {
        return modes(List.of(result.getPracticeId()), result.getWorkspaceId()).getFirst();
    }

    private List<FeedbackMode> modes(List<Long> practiceIds, long workspaceId) {
        var modes = feedbackModes.effectiveModes(workspaceId, practiceIds);
        return practiceIds.stream()
                .map(practiceId -> modes.getOrDefault(practiceId, FeedbackMode.OFF))
                .toList();
    }

    /** The work as it is now, or why it cannot be read: removed, no longer visible, or without consent. */
    private CurrentWork currentWork(long workspaceId, long itemId) {
        var rows = basis.findItems(workspaceId, List.of(itemId));
        if (rows.size() != 1 || rows.getFirst().getRemovedAt() != null)
            return new CurrentWork.Unavailable(FeedbackStopReason.ITEM_GONE);
        var ref = ref(workspaceId, rows.getFirst());
        var matching = sources.stream().filter(source -> source.supports(ref)).toList();
        if (matching.size() != 1) return new CurrentWork.Unavailable(FeedbackStopReason.ITEM_NOT_VISIBLE);
        try {
            return new CurrentWork.Read(matching.getFirst().pin(ref, null));
        } catch (ItemCaptureException unavailable) {
            return switch (unavailable.code()) {
                case ITEM_REMOVED -> new CurrentWork.Unavailable(FeedbackStopReason.ITEM_GONE);
                // Work whose source is not ready, such as a Slack thread whose words are not stored yet, cannot be
                // seen now. Only this piece is held, so the other pieces of a batch still get their checks.
                case ITEM_NOT_VISIBLE, SOURCE_NOT_READY ->
                    new CurrentWork.Unavailable(FeedbackStopReason.ITEM_NOT_VISIBLE);
                case CONSENT_WITHHELD -> new CurrentWork.Unavailable(FeedbackStopReason.CONSENT_WITHHELD);
                default -> throw unavailable;
            };
        }
    }

    /** Whether the tool refuses this server's access to the work for now. That is no missing evidence. */
    private boolean refusedForNow(long workspaceId, long itemId) {
        return basis.findItems(workspaceId, List.of(itemId)).stream()
                .map(row -> ref(workspaceId, row))
                .anyMatch(
                        ref -> sources.stream().anyMatch(source -> source.supports(ref) && source.refusedForNow(ref)));
    }

    private static ItemRef ref(long workspaceId, FeedbackBasisRepository.ItemRow row) {
        return new ItemRef(
                workspaceId,
                row.getId(),
                new ItemKind(row.getKind()),
                row.getSourceId(),
                row.getParentId(),
                row.getPath());
    }

    private sealed interface CurrentWork {
        record Read(ItemSnapshot snapshot) implements CurrentWork {}

        record Unavailable(FeedbackStopReason reason) implements CurrentWork {}
    }

    /** Why the work that feedback on the work names cannot be read now, or null when it can be or is not named. */
    private static @Nullable FeedbackStopReason unreadableWork(Feedback feedback, GateReads reads) {
        Long itemId = feedback.getItemId();
        if (feedback.getDestination() != FeedbackDestination.ON_WORK || itemId == null) return null;
        return reads.work(itemId) instanceof CurrentWork.Unavailable(FeedbackStopReason reason) ? reason : null;
    }

    /**
     * Why the work, as it is now, takes no feedback on it, or null when it does. Only feedback on the work is held:
     * the practice page and the conversation reach the developer alone, so they stay open on merged and draft work.
     * Merged or closed work takes none, because a note there can no longer change it. A draft takes none: review bots
     * wait for the work to be marked ready, and the ready event starts a review of every practice again.
     */
    private static @Nullable FeedbackStopReason workStateRefusal(
            Feedback feedback, List<Result> support, GateReads reads) {
        Long itemId = feedback.getItemId();
        if (feedback.getDestination() != FeedbackDestination.ON_WORK || itemId == null) return null;
        return switch (reads.work(itemId)) {
            case CurrentWork.Unavailable(FeedbackStopReason reason) -> reason;
            case CurrentWork.Read(ItemSnapshot snapshot) -> stateRefusal(support, snapshot, reads);
        };
    }

    private static @Nullable FeedbackStopReason stateRefusal(
            List<Result> support, ItemSnapshot snapshot, GateReads reads) {
        var state = snapshot.state();
        if ("MERGED".equals(state.get("state"))) return FeedbackStopReason.ITEM_MERGED;
        if ("CLOSED".equals(state.get("state"))) return FeedbackStopReason.ITEM_CLOSED;
        if ("DRAFT".equals(state.get("draftStatus"))) return FeedbackStopReason.ITEM_STATE_INELIGIBLE;
        return eligibleState(support, snapshot, reads) ? null : FeedbackStopReason.ITEM_STATE_INELIGIBLE;
    }

    private static boolean eligibleState(List<Result> support, ItemSnapshot snapshot, GateReads reads) {
        for (var result : support) {
            if (result.getPracticeVersionId() == null) return false;
            var version = reads.version(result.getPracticeVersionId());
            if (version.isEmpty()) return false;
            var required = version.get().requiredState();
            if (required == null) return false;
            for (var condition : required.entrySet()) {
                String value = snapshot.state().get(condition.getKey());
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
        private final Map<Long, CurrentWork> works = new HashMap<>();
        private final Map<Long, Boolean> refusals = new HashMap<>();
        private final Map<UUID, Set<Long>> stoppedByReview = new HashMap<>();
        private final Map<UUID, Boolean> scoped = new HashMap<>();
        private final Map<Long, FeedbackPlaces> placesByPractice = new HashMap<>();
        // Filled by prefetch for a batch; a single evaluation asks the evidence check for its own support.
        private @Nullable Set<UUID> deliverable;

        GateReads(long workspaceId) {
            this.workspaceId = workspaceId;
        }

        void prefetch(List<Feedback> pieces, Collection<Result> support) {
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
            deliverable = support.isEmpty()
                    ? Set.of()
                    : evidence.permitsForNewDelivery(workspaceId, support, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY);
            var ids = Set.copyOf(practiceIds(support));
            var pins = support.stream()
                    .map(Result::getPracticeVersionId)
                    .filter(Objects::nonNull)
                    .collect(Collectors.toSet());
            var present = practices.facts(workspaceId, ids);
            var checked = practices.feedbackContext(workspaceId, pins);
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

        boolean deliverable(List<Result> support) {
            var known = deliverable;
            if (known == null)
                return evidence.permitsForNewDelivery(workspaceId, support, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY)
                                .size()
                        == support.size();
            return support.stream().allMatch(result -> known.contains(result.getId()));
        }

        Optional<FeedbackContext> version(long id) {
            return versionsById.computeIfAbsent(
                    id,
                    key -> Optional.ofNullable(
                            practices.feedbackContext(workspaceId, Set.of(key)).get(key)));
        }

        CurrentWork work(long itemId) {
            return works.computeIfAbsent(itemId, key -> currentWork(workspaceId, key));
        }

        boolean refusedForNow(long itemId) {
            return refusals.computeIfAbsent(itemId, key -> FeedbackGate.this.refusedForNow(workspaceId, key));
        }

        boolean admitsWork(UUID reviewId) {
            return scoped.computeIfAbsent(reviewId, key -> reviews.admitsWork(workspaceId, key));
        }

        private @Nullable FeedbackStopReason versionRefusal(List<Result> support, Map<UUID, ResultValidity> sources) {
            boolean stale = false;
            boolean unverifiable = false;
            boolean workChanged = false;
            boolean practiceChanged = false;
            for (var result : support) {
                Long pin = result.getPracticeVersionId();
                // Historical or unpinned results cannot support delivery, even if the source is readable.
                if (pin == null || result.isMigratedHistory()) {
                    stale = true;
                    continue;
                }
                var version = version(pin);
                var practice = practicesById.computeIfAbsent(
                        result.getPracticeId(),
                        key -> Optional.ofNullable(
                                practices.facts(workspaceId, Set.of(key)).get(key)));
                if (version.isEmpty() || practice.isEmpty() || !practice.get().inUse()) {
                    stale = true;
                    continue;
                }
                var validity = ResultValidity.decide(
                        Objects.requireNonNull(sources.get(result.getId())),
                        result.getEndReason(),
                        version.get().reviewDigest(),
                        practice.get().current().reviewDigest());
                switch (validity) {
                    case ResultValidity.Current _ -> {}
                    case ResultValidity.Unverifiable _ -> unverifiable = true;
                    case ResultValidity.Old old -> {
                        stale = true;
                        workChanged |= old.reason() == ResultEndReason.WORK_CHANGED;
                        practiceChanged |= old.practiceChanged();
                    }
                }
            }
            if (stale) return FeedbackStopReason.versionChange(workChanged, practiceChanged);
            return unverifiable ? FeedbackStopReason.UNCORROBORATED : null;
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

        List<Long> practiceIds(Collection<Result> support) {
            return support.stream().map(Result::getPracticeId).toList();
        }

        List<FeedbackPlaces> places(List<Result> support) {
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
