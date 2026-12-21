package de.tum.cit.aet.hephaestus.mentor.handler;

import de.tum.cit.aet.hephaestus.agentruns.context.HistoryCopies;
import de.tum.cit.aet.hephaestus.agentruns.context.HistoryCopy;
import de.tum.cit.aet.hephaestus.mentor.proxy.dto.PracticePageSupportDTO;
import de.tum.cit.aet.hephaestus.mentor.proxy.dto.PrivateFeedbackHistoryDTO;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCompositionContext;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackHistoryQuery;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStore;
import de.tum.cit.aet.hephaestus.mentor.spi.PracticePageDecision;
import de.tum.cit.aet.hephaestus.mentor.spi.PracticePageSupport;
import de.tum.cit.aet.hephaestus.mentor.spi.PrivateFeedbackHistory;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultSnapshot;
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
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/** Checks historical support for the work draft and the practice page. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class FeedbackCompositionService {
    /** The newest matching pieces of earlier private feedback one composition reads. */
    static final int PRIVATE_HISTORY_LIMIT = 30;

    private final FeedbackStore feedback;
    private final ResultHistoryQuery history;
    private final HistoryCopies copies;
    private final FeedbackHistoryQuery feedbackHistory;
    private final ProductReferenceQuery references;

    /**
     * What the mentor's practice-page call is given: its page support and the earlier feedback on the practice page,
     * without the points that the person answered before {@code answerAsOf}. A note in the person's private conversation
     * is no input to it (ADR 0160, amendment of 2026-12-14, item 6).
     */
    public Read readForPracticePage(
            long workspaceId,
            UUID reviewId,
            List<AdmittedResultSnapshot> admitted,
            Set<UUID> answeredResultIds,
            Instant answerAsOf) {
        return read(workspaceId, reviewId, admitted, true, answeredResultIds, answerAsOf);
    }

    /** Preparation rechecks routing and page support only; earlier private feedback is no input to it. */
    public Read readForPreparation(ReviewJob job, List<AdmittedResultSnapshot> admitted) {
        return read(job.getWorkspaceId(), job.getReviewId(), admitted, false, Set.of(), null);
    }

    /** The read that checks a practice-page answer: what its session read, with the same answered results and cutoff. */
    Read readForPreparation(
            long workspaceId,
            UUID reviewId,
            List<AdmittedResultSnapshot> admitted,
            Set<UUID> answeredResultIds,
            Instant answerAsOf) {
        return read(workspaceId, reviewId, admitted, false, answeredResultIds, answerAsOf);
    }

    /** Only the practice-page prompt reads earlier feedback. */
    private Read read(
            long workspaceId,
            UUID reviewId,
            List<AdmittedResultSnapshot> admitted,
            boolean readHistory,
            Set<UUID> answeredResultIds,
            @Nullable Instant answerAsOf) {
        var people = admitted.stream()
                .map(row -> row.candidate().developerId())
                .distinct()
                .toList();
        if (people.size() != 1 || people.getFirst() == null)
            return new Read(new FeedbackCompositionContext(null, null), List.of(), List.of(), null, Map.of());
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
        var routes = readHistory ? routes(context, retained) : List.<PrivateFeedbackHistory.Route>of();
        PrivateFeedbackHistory said = routes.isEmpty()
                ? null
                : feedbackHistory
                        .forPrivateComposition(workspaceId, reviewId, developer, routes, PRIVATE_HISTORY_LIMIT)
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
        Map<Long, ItemRefDTO> items = readHistory && !retained.isEmpty()
                ? references.items(
                        workspaceId,
                        retained.stream()
                                .map(ResultHistoryEntry::itemId)
                                .distinct()
                                .toList())
                : Map.of();
        return new Read(context, readCopies, retained, said, items);
    }

    private static List<PrivateFeedbackHistory.Route> routes(
            FeedbackCompositionContext context, List<ResultHistoryEntry> retained) {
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
     */
    public record Read(
            FeedbackCompositionContext context,
            List<HistoryCopy> copies,
            List<ResultHistoryEntry> support,
            @Nullable PrivateFeedbackHistory privateHistory,
            Map<Long, ItemRefDTO> supportItems) {
        public Read {
            copies = List.copyOf(copies);
            support = List.copyOf(support);
            supportItems = Map.copyOf(supportItems);
        }
    }
}
