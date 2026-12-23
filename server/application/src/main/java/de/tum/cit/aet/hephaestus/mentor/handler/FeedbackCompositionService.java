package de.tum.cit.aet.hephaestus.mentor.handler;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.agentruns.context.HistoryCopies;
import de.tum.cit.aet.hephaestus.agentruns.context.HistoryCopy;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackAnchor;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyInput;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.mentor.feedback.DeveloperTextSanitizer;
import de.tum.cit.aet.hephaestus.mentor.feedback.text.ComposedFeedback;
import de.tum.cit.aet.hephaestus.mentor.feedback.text.FeedbackTextRefusedException;
import de.tum.cit.aet.hephaestus.mentor.handler.composition.FeedbackPackage;
import de.tum.cit.aet.hephaestus.mentor.proxy.dto.ConversationEligibilityDTO;
import de.tum.cit.aet.hephaestus.mentor.proxy.dto.PracticePageSupportDTO;
import de.tum.cit.aet.hephaestus.mentor.proxy.dto.PrivateFeedbackHistoryDTO;
import de.tum.cit.aet.hephaestus.mentor.spi.ConversationDecision;
import de.tum.cit.aet.hephaestus.mentor.spi.ConversationEligibility;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCompositionContext;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackDraft;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackHistoryQuery;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackRepair;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStore;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStore.PageAnswerWindow;
import de.tum.cit.aet.hephaestus.mentor.spi.PracticePageDecision;
import de.tum.cit.aet.hephaestus.mentor.spi.PracticePageSupport;
import de.tum.cit.aet.hephaestus.mentor.spi.PreparedPackage;
import de.tum.cit.aet.hephaestus.mentor.spi.PreparedReviewOnWork;
import de.tum.cit.aet.hephaestus.mentor.spi.PreparedReviewQuery;
import de.tum.cit.aet.hephaestus.mentor.spi.PrivateFeedbackHistory;
import de.tum.cit.aet.hephaestus.mentor.spi.PrivateFeedbackProgress;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.handler.AdmissionConflictException;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultHistoryEntry;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultHistoryQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.work.api.ItemRefDTO;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackDestination;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/** Checks historical copy authority and prepares one feedback package from the permitted composition. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class FeedbackCompositionService {
    /** The newest matching pieces of earlier private feedback one composition reads. */
    static final int PRIVATE_HISTORY_LIMIT = 30;

    private static final Set<FeedbackDestination> PRIVATE_DESTINATIONS =
            Set.of(FeedbackDestination.PRACTICE_PAGE, FeedbackDestination.CONVERSATION);

    private final FeedbackStore feedback;
    private final PreparedReviewQuery preparedReviews;
    private final CompositionRecords records;
    private final ResultHistoryQuery history;
    private final HistoryCopies copies;
    private final FeedbackHistoryQuery feedbackHistory;
    private final FeedbackRepair repairs;
    private final ProductReferenceQuery references;

    public PreparedPackage prepare(
            ReviewJob job,
            FeedbackPackage request,
            List<AdmittedResultSnapshot> rows,
            Read context,
            Map<ComposedFeedback.Anchor, FeedbackAnchor> anchors,
            boolean publicAlreadyAccepted) {
        var drafts = checkedDrafts(job, request, rows, context, anchors, publicAlreadyAccepted).stream()
                .map(draft -> draft.withCopiedPeople(context.copiedPeople()))
                .toList();
        long workspaceId = job.getWorkspaceId();
        var reviewId = job.getReviewId();
        var prepared = feedback.prepareAll(workspaceId, reviewId, drafts, context.pageAnswerWindow());
        if (request.publicComposition()
                && publicAlreadyAccepted
                && !prepared.packageDigest().equals(records.publicDigest(workspaceId, job.getId())))
            throw new AdmissionConflictException();
        if (request.publicComposition())
            records.publicReviewAccepted(
                    workspaceId,
                    reviewId,
                    job.getId(),
                    job.getAttempt(),
                    prepared.preparedAt(),
                    prepared.packageDigest());
        for (var draft : drafts) {
            var receipt = prepared.pieces().stream()
                    .filter(piece -> piece.feedbackId().equals(draft.id()))
                    .findFirst()
                    .orElseThrow();
            if (draft.destination() != FeedbackDestination.ON_WORK)
                records.privatePrepared(workspaceId, reviewId, job.getId(), draft.destination(), receipt.preparedAt());
        }
        return prepared;
    }

    /** Whether any job of the job's review had its public composition accepted. */
    public boolean publicReviewed(ReviewJob job) {
        return records.publicReviewed(job.getWorkspaceId(), job.getReviewId());
    }

    public void check(
            ReviewJob job,
            FeedbackPackage request,
            List<AdmittedResultSnapshot> rows,
            Read context,
            Map<ComposedFeedback.Anchor, FeedbackAnchor> anchors,
            boolean publicAlreadyAccepted) {
        checkedDrafts(job, request, rows, context, anchors, publicAlreadyAccepted);
    }

    public boolean ownCopy(ReviewJob job, UUID target) {
        return target.equals(
                repairs.status(job.getWorkspaceId(), job.getReviewId()).feedbackId());
    }

    public @Nullable PreparedPackage repair(
            ReviewJob job,
            FeedbackPackage request,
            List<AdmittedResultSnapshot> rows,
            Read context,
            Map<ComposedFeedback.Anchor, FeedbackAnchor> anchors,
            boolean publish) {
        if (!request.publicComposition() || request.editOf() == null) throw new AdmissionConflictException();
        var drafts = FeedbackDraftBuilder.build(job, request, rows, context.support(), anchors);
        if (drafts.size() != 1) throw new AdmissionConflictException();
        var draft = drafts.getFirst().withCopiedPeople(context.copiedPeople());
        Long itemId = draft.itemId();
        if (draft.destination() != FeedbackDestination.ON_WORK || itemId == null)
            throw new AdmissionConflictException();
        var refusal = feedbackHistory.publicationRefusal(
                job.getWorkspaceId(), itemId, job.getReviewId(), draft.developerId(), request.publicationContext());
        if (refusal.isPresent()) throw new PublicationContextRefusedException(refusal.get());
        String draftId = request.draftId(job.getReviewId());
        if (!publish) {
            repairs.check(draft, request.editOf(), draftId);
            return null;
        }
        var receipt = repairs.prepare(draft, request.editOf(), draftId);
        if (records.publicDigest(job.getWorkspaceId(), job.getId()) == null)
            records.publicReviewAccepted(
                    job.getWorkspaceId(),
                    job.getReviewId(),
                    job.getId(),
                    job.getAttempt(),
                    receipt.preparedAt(),
                    receipt.packageDigest());
        return receipt;
    }

    private List<FeedbackDraft> checkedDrafts(
            ReviewJob job,
            FeedbackPackage request,
            List<AdmittedResultSnapshot> rows,
            Read context,
            Map<ComposedFeedback.Anchor, FeedbackAnchor> anchors,
            boolean publicAlreadyAccepted) {
        var drafts = FeedbackDraftBuilder.build(job, request, rows, context.support(), anchors);
        boolean hasPublic = drafts.stream().anyMatch(draft -> draft.destination() == FeedbackDestination.ON_WORK);
        if (hasPublic && !request.publicComposition()) throw new AdmissionConflictException();
        if (request.publicComposition()
                && publicAlreadyAccepted
                && records.publicDigest(job.getWorkspaceId(), job.getId()) == null)
            throw new AdmissionConflictException();
        // An accepted package replays below by its digest; only a first acceptance is checked against current history.
        if (request.publicComposition() && !publicAlreadyAccepted)
            for (var draft : drafts) {
                Long itemId = draft.itemId();
                if (draft.destination() != FeedbackDestination.ON_WORK
                        || draft.state() == FeedbackState.WITHHELD
                        || draft.copies().isEmpty()
                        || itemId == null) continue;
                requireNoteWords(draft);
                var refusal = feedbackHistory.publicationRefusal(
                        job.getWorkspaceId(),
                        itemId,
                        job.getReviewId(),
                        draft.developerId(),
                        request.publicationContext());
                if (refusal.isPresent()) throw new PublicationContextRefusedException(refusal.get());
            }
        feedback.checkPackage(job.getWorkspaceId(), job.getReviewId(), drafts, context.pageAnswerWindow());
        return drafts;
    }

    /**
     * Refuses a line note of which preparation would keep nothing, because it removes each sentence that uses an
     * internal review term. Preparation would skip that note and send the others, so the composer rewrites it instead.
     */
    private static void requireNoteWords(FeedbackDraft draft) {
        var notes = draft.copies().stream()
                .filter(copy -> copy.kind() == FeedbackCopyKind.LINE_NOTE)
                .map(FeedbackCopyInput::body)
                .toList();
        for (int index = 0; index < notes.size(); index++)
            if (DeveloperTextSanitizer.sanitize(notes.get(index)).isBlank())
                throw new FeedbackTextRefusedException(
                        draft.destination(), "ONLY_REVIEW_TERMS", "notes[" + index + "]");
    }

    /** The review on the work that the job's review prepared, as it was composed. */
    public Optional<PreparedReviewOnWork> preparedReviewOnWork(ReviewJob job) {
        return preparedReviews.preparedReviewOnWork(job.getWorkspaceId(), job.getReviewId());
    }

    /** What private composition is given: its routing, its page support, and the earlier feedback on its open routes. */
    public Read read(ReviewJob job, List<AdmittedResultSnapshot> admitted) {
        return read(
                job.getWorkspaceId(),
                job.getReviewId(),
                admitted,
                PRIVATE_DESTINATIONS,
                PRIVATE_DESTINATIONS,
                Set.of(),
                null);
    }

    Read read(ReviewJob job, List<AdmittedResultSnapshot> admitted, Set<UUID> answeredResultIds, Instant answerAsOf) {
        return read(
                job.getWorkspaceId(),
                job.getReviewId(),
                admitted,
                PRIVATE_DESTINATIONS,
                PRIVATE_DESTINATIONS,
                answeredResultIds,
                answerAsOf);
    }

    /**
     * What the mentor's practice-page call is given: its page support and the earlier feedback on the practice page,
     * without the points that the person answered before {@code answerAsOf}. A note in the person's private conversation
     * is no input to it (ADR 0160, amendment of 2026-12-14, item 6). It still counts in the window of the newest pieces,
     * so the call is given no card that a composition of both destinations would leave out.
     */
    public Read readForPracticePage(
            long workspaceId,
            UUID reviewId,
            List<AdmittedResultSnapshot> admitted,
            Set<UUID> answeredResultIds,
            Instant answerAsOf) {
        return read(
                workspaceId,
                reviewId,
                admitted,
                PRIVATE_DESTINATIONS,
                Set.of(FeedbackDestination.PRACTICE_PAGE),
                answeredResultIds,
                answerAsOf);
    }

    /** Preparation rechecks routing and page support only; earlier private feedback is no input to it. */
    public Read readForPreparation(ReviewJob job, List<AdmittedResultSnapshot> admitted) {
        return readForPreparation(job, admitted, null);
    }

    Read readForPreparation(ReviewJob job, List<AdmittedResultSnapshot> admitted, @Nullable Instant answerAsOf) {
        return read(job.getWorkspaceId(), job.getReviewId(), admitted, Set.of(), Set.of(), Set.of(), answerAsOf);
    }

    /** The read that checks a practice-page answer: what its session read, with the same answered results and cutoff. */
    Read readForPreparation(
            long workspaceId,
            UUID reviewId,
            List<AdmittedResultSnapshot> admitted,
            Set<UUID> answeredResultIds,
            Instant answerAsOf) {
        return read(workspaceId, reviewId, admitted, Set.of(), Set.of(), answeredResultIds, answerAsOf);
    }

    /** The private feedback this review already prepared on these admitted results, for the one person they name. */
    public PrivateFeedbackProgress privateProgress(ReviewJob job, List<AdmittedResultSnapshot> admitted) {
        var people = admitted.stream()
                .map(row -> row.candidate().developerId())
                .distinct()
                .toList();
        if (people.size() != 1 || people.getFirst() == null) return PrivateFeedbackProgress.NONE;
        return feedback.privateProgress(
                job.getWorkspaceId(),
                job.getReviewId(),
                Objects.requireNonNull(people.getFirst()),
                admitted.stream().map(AdmittedResultSnapshot::id).toList());
    }

    /**
     * @param earlier the private destinations whose newest earlier feedback is read; none reads no feedback
     * @param given the destinations whose feedback of that read the composition is given
     */
    private Read read(
            long workspaceId,
            UUID reviewId,
            List<AdmittedResultSnapshot> admitted,
            Set<FeedbackDestination> earlier,
            Set<FeedbackDestination> given,
            Set<UUID> answeredResultIds,
            @Nullable Instant answerAsOf) {
        var people = admitted.stream()
                .map(row -> row.candidate().developerId())
                .distinct()
                .toList();
        if (people.size() != 1 || people.getFirst() == null)
            return new Read(
                    new FeedbackCompositionContext(null, null), List.of(), List.of(), null, Map.of(), null, answerAsOf);
        long developer = Objects.requireNonNull(people.getFirst());
        var resultIds = admitted.stream().map(AdmittedResultSnapshot::id).toList();
        var context = answerAsOf == null
                ? feedback.compositionContext(workspaceId, reviewId, resultIds)
                : feedback.compositionContext(workspaceId, reviewId, resultIds, answeredResultIds, answerAsOf);
        var support = context.practicePageSupport();
        var retained = new ArrayList<ResultHistoryEntry>();
        if (support != null && support.state() == PracticePageSupport.State.COMPLETE) {
            supported:
            for (var practice : support.practices())
                for (var occurrence : practice.occurrences()) {
                    var result = history.find(
                                    workspaceId,
                                    occurrence.resultId(),
                                    developer,
                                    SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW)
                            .orElse(null);
                    if (result == null
                            || !result.copyAuthorityComplete()
                            || !Long.valueOf(developer).equals(result.developerAccountId())
                            || result.outcome() != ResultOutcome.NOT_MET
                            || !practice.practiceSlug().equals(result.practiceSlug())
                            || !occurrence.itemId().equals(Long.toString(result.itemId()))
                            || !occurrence.itemKind().equals(result.itemKind())
                            || !Objects.equals(occurrence.summary(), result.summary())
                            || !Objects.equals(occurrence.explanation(), result.explanation())
                            || !Objects.equals(occurrence.evidence(), result.evidence())
                            || !occurrence.recordedAt().equals(result.recordedAt())) {
                        var conversationOnly = context.nothingNew().get(FeedbackDestination.CONVERSATION);
                        context = new FeedbackCompositionContext(
                                new PracticePageSupport(
                                        PracticePageSupport.State.REFUSED,
                                        support.readAt(),
                                        List.of(),
                                        "Copy authority for historical support is unavailable"),
                                context.conversationEligibility(),
                                conversationOnly == null
                                        ? Map.of()
                                        : Map.of(FeedbackDestination.CONVERSATION, conversationOnly));
                        retained.clear();
                        break supported;
                    }
                    if (retained.stream().noneMatch(entry -> entry.resultId().equals(result.resultId())))
                        retained.add(result);
                }
        }
        var routes = earlier.isEmpty()
                ? List.<PrivateFeedbackHistory.Route>of()
                : routes(context, admitted, retained).stream()
                        .filter(route -> earlier.contains(route.destination()))
                        .toList();
        PrivateFeedbackHistory said = routes.isEmpty()
                ? null
                : feedbackHistory
                        .forPrivateComposition(workspaceId, reviewId, developer, routes, PRIVATE_HISTORY_LIMIT)
                        .map(found -> new PrivateFeedbackHistory(
                                found.readAt(),
                                found.maxEntries(),
                                found.hasMore(),
                                found.withoutCopyAuthority(),
                                found.entries().stream()
                                        .filter(entry ->
                                                given.contains(entry.feedback().destination()))
                                        .toList()))
                        .orElse(null);
        var readCopies = new ArrayList<HistoryCopy>();
        if (said != null)
            said.entries().stream()
                    .map(entry -> copies.of(entry.feedback().custody()))
                    .forEach(readCopies::add);
        retained.stream()
                .map(entry -> new HistoryCopy(
                        entry.copyAuthorityComplete(),
                        entry.copiedIdentities(),
                        entry.repositoryIds(),
                        entry.sourceJobIds()))
                .forEach(readCopies::add);
        Map<Long, ItemRefDTO> items = !earlier.isEmpty() && !retained.isEmpty()
                ? references.items(
                        workspaceId,
                        retained.stream()
                                .map(ResultHistoryEntry::itemId)
                                .distinct()
                                .toList())
                : Map.of();
        return new Read(context, readCopies, retained, said, items, null, answerAsOf);
    }

    /**
     * The private destinations this same read opened, each for its own practice: a practice page by the support it
     * admits, a conversation by the NOT_MET result it admits. A practice open on one destination opens no other.
     */
    private static List<PrivateFeedbackHistory.Route> routes(
            FeedbackCompositionContext context,
            List<AdmittedResultSnapshot> admitted,
            List<ResultHistoryEntry> retained) {
        var routes = new LinkedHashSet<PrivateFeedbackHistory.Route>();
        var page = context.practicePageSupport();
        if (page != null && page.state() == PracticePageSupport.State.COMPLETE)
            for (var practice : page.practices())
                if (practice.decision() == PracticePageDecision.ADMIT)
                    retained.stream()
                            .filter(entry -> entry.practiceSlug().equals(practice.practiceSlug()))
                            .map(entry -> new PrivateFeedbackHistory.Route(
                                    entry.practiceId(), FeedbackDestination.PRACTICE_PAGE))
                            .forEach(routes::add);
        var conversation = context.conversationEligibility();
        if (conversation != null && conversation.state() == ConversationEligibility.State.COMPLETE)
            for (var decision : conversation.results())
                if (decision.decision() == ConversationDecision.ADMIT)
                    admitted.stream()
                            .filter(row -> row.id().equals(decision.resultId())
                                    && row.candidate().outcome() == ResultOutcome.NOT_MET)
                            .map(row -> new PrivateFeedbackHistory.Route(
                                    row.candidate().practiceId(), FeedbackDestination.CONVERSATION))
                            .forEach(routes::add);
        return List.copyOf(routes);
    }

    public static @Nullable PracticePageSupportDTO page(Read read) {
        var support = read.context().practicePageSupport();
        if (support == null) return null;
        if (support.state() != PracticePageSupport.State.COMPLETE)
            return new PracticePageSupportDTO.Closed(support.state(), support.readAt(), support.refusal());
        return new PracticePageSupportDTO.Complete(
                support.state(),
                support.readAt(),
                support.practices().stream()
                        .map(practice -> new PracticePageSupportDTO.PracticeSupportDTO(
                                practice.practiceSlug(),
                                practice.decision(),
                                practice.stopReason(),
                                practice.occurrences().stream()
                                        .map(row -> new PracticePageSupportDTO.SupportOccurrenceDTO(
                                                row.resultId(),
                                                row.itemKind(),
                                                row.itemId(),
                                                read.supportItems().get(Long.parseLong(row.itemId())),
                                                row.outcome(),
                                                row.origin(),
                                                row.summary(),
                                                row.explanation(),
                                                row.evidence(),
                                                row.practiceVersionId(),
                                                row.recordedAt()))
                                        .toList()))
                        .toList());
    }

    public static @Nullable ConversationEligibilityDTO conversation(Read read) {
        var eligibility = read.context().conversationEligibility();
        return eligibility == null
                ? null
                : new ConversationEligibilityDTO(
                        eligibility.state(),
                        eligibility.readAt(),
                        eligibility.results().stream()
                                .map(row -> new ConversationEligibilityDTO.ResultDecisionDTO(
                                        row.resultId(), row.decision(), row.stopReason()))
                                .toList());
    }

    public static @Nullable PrivateFeedbackHistoryDTO privateHistory(Read read) {
        var said = read.privateHistory();
        if (said == null) return null;
        var delivered = new ArrayList<PrivateFeedbackHistoryDTO.Delivered>();
        var queued = new ArrayList<PrivateFeedbackHistoryDTO.Queued>();
        for (var entry : said.entries()) {
            var row = entry.feedback();
            var basedOn = entry.basedOn().stream()
                    .map(basis -> new PrivateFeedbackHistoryDTO.Basis(
                            basis.resultId(), basis.practiceSlug(), basis.practiceVersionId(), basis.outcome()))
                    .toList();
            // The history owner decides which words may be copied. A claim that no longer holds was still said;
            // recordedClaimCurrentness says the claim's state, never whether it was said.
            String body = row.body();
            var deliveredAt = row.deliveredAt();
            String practice = entry.replaceablePracticeSlug();
            if (deliveredAt != null)
                delivered.add(new PrivateFeedbackHistoryDTO.Delivered(
                        row.feedbackId(),
                        row.destination(),
                        deliveredAt,
                        entry.currentness(),
                        entry.withdrawn(),
                        basedOn,
                        body == null
                                ? null
                                : row.destination() == FeedbackDestination.CONVERSATION
                                        ? PrivateFeedbackHistoryDTO.BodyRole.CONVERSATION_NOTES
                                        : PrivateFeedbackHistoryDTO.BodyRole.PRACTICE_PAGE_CARD,
                        body));
            else if (practice != null)
                // Its feedback ID is its thread key: preparation replaces exactly this queued piece.
                queued.add(new PrivateFeedbackHistoryDTO.Queued(
                        row.feedbackId().toString(),
                        row.feedbackId(),
                        row.destination(),
                        practice,
                        row.createdAt(),
                        entry.currentness(),
                        basedOn,
                        body == null ? null : PrivateFeedbackHistoryDTO.BodyRole.CONVERSATION_NOTES,
                        body));
        }
        return new PrivateFeedbackHistoryDTO(
                said.readAt(),
                new PrivateFeedbackHistoryDTO.Coverage(said.maxEntries(), said.hasMore(), said.withoutCopyAuthority()),
                delivered,
                queued);
    }

    /**
     * @param privateHistory null when it was not read: no single developer, no open private route, a preparation
     *     read, or no membership
     * @param copiedPeople as {@link FeedbackDraft#copiedPeople()}, for every piece prepared from this read
     * @param answerAsOf the composition plan's database cutoff for answers, if this read belongs to a plan
     */
    public record Read(
            FeedbackCompositionContext context,
            List<HistoryCopy> copies,
            List<ResultHistoryEntry> support,
            @Nullable PrivateFeedbackHistory privateHistory,
            Map<Long, ItemRefDTO> supportItems,
            @Nullable List<PersonCopyIdentity> copiedPeople,
            @Nullable Instant answerAsOf) {
        public Read {
            copies = List.copyOf(copies);
            support = List.copyOf(support);
            supportItems = Map.copyOf(supportItems);
            copiedPeople = copiedPeople == null ? null : List.copyOf(copiedPeople);
        }

        Read withCopiedPeople(@Nullable List<PersonCopyIdentity> people) {
            return new Read(context, copies, support, privateHistory, supportItems, people, answerAsOf);
        }

        @Nullable
        PageAnswerWindow pageAnswerWindow() {
            return answerAsOf == null
                    ? null
                    : new PageAnswerWindow(
                            answerAsOf,
                            support.stream().map(ResultHistoryEntry::resultId).collect(Collectors.toUnmodifiableSet()));
        }
    }
}
