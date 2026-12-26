package de.tum.cit.aet.hephaestus.mentor.feedback.delivery;

import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackGate;
import de.tum.cit.aet.hephaestus.mentor.feedback.PreviousPracticePageFeedback;
import de.tum.cit.aet.hephaestus.mentor.spi.ConversationDecision;
import de.tum.cit.aet.hephaestus.mentor.spi.ConversationEligibility;
import de.tum.cit.aet.hephaestus.mentor.spi.ConversationReadinessQuery;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCompositionContext;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.mentor.spi.PracticePageDecision;
import de.tum.cit.aet.hephaestus.mentor.spi.PracticePageSupport;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeVersions;
import de.tum.cit.aet.hephaestus.practices.contract.PresentPractice;
import de.tum.cit.aet.hephaestus.practices.contract.VersionFacts;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.AnsweredProblems;
import de.tum.cit.aet.hephaestus.reviews.spi.ProblemHistoryEntry;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultHistoryEntry;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultHistoryQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class FeedbackCompositionContextService {
    private final ReviewSnapshotQuery reviews;
    private final ResultRepository results;
    private final PracticeVersions practices;
    private final PracticePageSupportReader pageSupport;
    private final PracticePageFeedbackRouter pageRouter;
    private final FeedbackGate gate;
    private final ResultHistoryQuery history;
    private final ConversationReadinessQuery conversation;
    private final AnsweredProblems answers;
    private final ProductItemQuery items;
    private final Clock clock;

    public FeedbackCompositionContext read(long workspaceId, UUID reviewId, List<UUID> admittedResultIds) {
        return read(workspaceId, reviewId, admittedResultIds, Set.of(), null);
    }

    public FeedbackCompositionContext read(
            long workspaceId,
            UUID reviewId,
            List<UUID> admittedResultIds,
            Set<UUID> answeredResultIds,
            @Nullable Instant answerAsOf) {
        var now = clock.instant();
        var review = reviews.find(workspaceId, reviewId).orElseThrow();
        if (review.kind() != ReviewKind.ITEM) return refused(now, "SCAN_HAS_NO_DEVELOPER_FEEDBACK");
        var ids = admittedResultIds.stream().distinct().toList();
        var rows = results.findByWorkspaceIdAndIdIn(workspaceId, ids);
        if (ids.size() != admittedResultIds.size()
                || rows.size() != ids.size()
                || rows.stream()
                        .anyMatch(row -> row.getWorkspaceId() != workspaceId
                                || !row.getReviewId().equals(reviewId)
                                || row.getItemId() != review.item().itemId()
                                || review.practices().stream().noneMatch(p -> p.practiceId() == row.getPracticeId())))
            throw new IllegalArgumentException("Composition must use this review's admitted results.");
        var ordered = rows.stream().collect(Collectors.toMap(Result::getId, row -> row));
        var negatives = ids.stream()
                .map(ordered::get)
                .filter(Objects::nonNull)
                .filter(row -> row.getOutcome() == ResultOutcome.NOT_MET)
                .toList();
        if (negatives.isEmpty()) return complete(now, List.of(), List.of());
        // Both routes stay open while the tool refuses the work, so the composition is handed on instead of withheld.
        if (items.refusedForNow(review.item())) return unavailable(now);
        var developers =
                negatives.stream().map(Result::getDeveloperId).distinct().toList();
        if (developers.size() != 1 || developers.getFirst() == null) return unavailable(now);
        long developer = Objects.requireNonNull(developers.getFirst());
        var page = new ArrayList<PracticePageSupport.PracticeSupport>();
        var closedPage = new ArrayList<UUID>();
        boolean pageUnavailable = false;
        var practiceIds = negatives.stream().map(Result::getPracticeId).collect(Collectors.toCollection(TreeSet::new));
        var present = practices.practices(workspaceId, practiceIds);
        for (long practiceId : practiceIds) {
            var about = negatives.stream()
                    .filter(row -> row.getPracticeId() == practiceId)
                    .findFirst()
                    .orElseThrow();
            var practice = Optional.ofNullable(present.get(practiceId))
                    .filter(PresentPractice::inUse)
                    .orElseThrow();
            var selection = pageSupport.select(workspaceId, developer, practiceId, reviewId, now, answerAsOf);
            var support = selection.evidence();
            var decision = pageDecision(about, support, selection, now);
            List<PracticePageSupport.Occurrence> occurrences = List.of();
            if (decision.decision() == PracticePageDecision.ADMIT) {
                var authorized = new ArrayList<ResultHistoryEntry>();
                for (var row : support) {
                    var entry = history.find(
                                    workspaceId, row.getId(), developer, SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW)
                            .filter(e -> e.resultId().equals(row.getId())
                                    && e.itemId() == row.getItemId()
                                    && e.copyAuthorityComplete()
                                    && e.developerAccountId() != null
                                    && Objects.equals(e.developerAccountId(), developer)
                                    && e.practiceId() == practiceId
                                    && e.outcome() == ResultOutcome.NOT_MET
                                    && e.summary() != null
                                    && e.endedAt() == null);
                    if (entry.isEmpty()) {
                        pageUnavailable = true;
                        break;
                    }
                    authorized.add(entry.orElseThrow());
                }
                if (pageUnavailable) break;
                var candidates = negatives.stream()
                        .filter(row -> row.getPracticeId() == practiceId)
                        .toList();
                var answered = answerAsOf == null
                        ? Set.<UUID>of()
                        : answers.answered(
                                workspaceId,
                                developer,
                                authorized.stream()
                                        .flatMap(entry -> entry.problems().stream())
                                        .map(ProblemHistoryEntry::problemId)
                                        .distinct()
                                        .toList(),
                                answerAsOf,
                                reviewId);
                // An occurrence carries result-level words. Keep them out if they could include an answered problem.
                var deliverySince = selection
                        .previous()
                        .map(PreviousPracticePageFeedback.Previous::deliveryEvidenceSince)
                        .orElse(Instant.MIN);
                var byResult = support.stream().collect(Collectors.toMap(Result::getId, row -> row));
                var visible = authorized.stream()
                        .filter(entry -> entry.recordedAt().isAfter(deliverySince))
                        .filter(entry ->
                                entry.problems().stream().noneMatch(problem -> answered.contains(problem.problemId())))
                        .toList();
                if (candidates.stream().allMatch(row -> answeredResultIds.contains(row.getId()))
                        || (visible.size() < authorized.size()
                                && (visible.isEmpty()
                                        || !pageRouter.supportsPattern(
                                                about,
                                                visible.stream()
                                                        .map(entry ->
                                                                Objects.requireNonNull(byResult.get(entry.resultId())))
                                                        .toList())))) {
                    decision =
                            new PageAdmission(PracticePageDecision.RECENTLY_SURFACED, FeedbackStopReason.NOTHING_NEW);
                } else {
                    occurrences = visible.stream()
                            .map(e -> {
                                Long versionId = Objects.requireNonNull(byResult.get(e.resultId()))
                                        .getPracticeVersionId();
                                return new PracticePageSupport.Occurrence(
                                        e.resultId(),
                                        e.itemKind(),
                                        Long.toString(e.itemId()),
                                        e.outcome(),
                                        e.origin(),
                                        Objects.requireNonNull(e.summary()),
                                        e.explanation(),
                                        e.evidence(),
                                        versionId == null ? null : versionId.toString(),
                                        e.recordedAt());
                            })
                            .toList();
                }
            }
            if (decision.stopReason() == FeedbackStopReason.NOTHING_NEW)
                negatives.stream()
                        .filter(row -> row.getPracticeId() == practiceId)
                        .map(Result::getId)
                        .forEach(closedPage::add);
            page.add(new PracticePageSupport.PracticeSupport(
                    practice.slug(), decision.decision(), decision.stopReason(), occurrences));
        }
        var routes = new ArrayList<ConversationEligibility.ResultDecision>();
        var closedConversation = new ArrayList<UUID>();
        for (var row : negatives) {
            var admission = conversationDecision(review, row);
            if (admission.decision() == ConversationDecision.ADMIT && answeredResultIds.contains(row.getId())) {
                closedConversation.add(row.getId());
                admission =
                        new ConversationAdmission(ConversationDecision.GATE_REFUSED, FeedbackStopReason.NOTHING_NEW);
            }
            routes.add(new ConversationEligibility.ResultDecision(
                    row.getId(), admission.decision(), admission.stopReason()));
        }
        var nothingNew = new EnumMap<FeedbackDestination, List<UUID>>(FeedbackDestination.class);
        if (!pageUnavailable && !closedPage.isEmpty())
            nothingNew.put(FeedbackDestination.PRACTICE_PAGE, List.copyOf(closedPage));
        if (!closedConversation.isEmpty())
            nothingNew.put(FeedbackDestination.CONVERSATION, List.copyOf(closedConversation));
        return new FeedbackCompositionContext(
                pageUnavailable
                        ? new PracticePageSupport(
                                PracticePageSupport.State.UNAVAILABLE, now, List.of(), "HISTORY_UNAVAILABLE")
                        : new PracticePageSupport(PracticePageSupport.State.COMPLETE, now, page, null),
                new ConversationEligibility(ConversationEligibility.State.COMPLETE, now, routes),
                nothingNew);
    }

    private static FeedbackCompositionContext unavailable(Instant now) {
        return new FeedbackCompositionContext(
                new PracticePageSupport(PracticePageSupport.State.UNAVAILABLE, now, List.of(), null),
                new ConversationEligibility(ConversationEligibility.State.UNAVAILABLE, now, List.of()));
    }

    public record PageAdmission(
            PracticePageDecision decision, @Nullable FeedbackStopReason stopReason) {}

    public PageAdmission pageDecision(
            Result about, List<Result> support, PracticePageSupportReader.Selection selection, Instant now) {
        if (role(about) == null)
            return new PageAdmission(
                    PracticePageDecision.UNATTRIBUTABLE_SUBJECT, FeedbackStopReason.PUBLIC_SUBJECT_INELIGIBLE);
        if (gate.mode(about) == FeedbackMode.OFF)
            return new PageAdmission(PracticePageDecision.FEEDBACK_OFF, FeedbackStopReason.FEEDBACK_OFF);
        if (pageSupport.isBackfillOnly(about.getWorkspaceId(), support))
            return new PageAdmission(PracticePageDecision.BACKFILL_HELD, FeedbackStopReason.BACKFILL_QUIET);
        var review = reviews.find(about.getWorkspaceId(), about.getReviewId()).orElseThrow();
        var check = gate.evaluateComposition(
                review,
                Objects.requireNonNull(about.getDeveloperId()),
                support.isEmpty() ? List.of(about) : support,
                FeedbackDestination.PRACTICE_PAGE);
        if (!check.allowed())
            return new PageAdmission(PracticePageDecision.GATE_REFUSED, Objects.requireNonNull(check.reason()));
        // Support starts where the previous card left off (when it was prepared, or closed), so a result recorded no
        // later than that has no new support: that is nothing new, not missing evidence.
        if (support.isEmpty())
            return selection
                            .previous()
                            .filter(card -> !about.getRecordedAt().isAfter(card.nextEvidenceSince(Instant.EPOCH)))
                            .isPresent()
                    ? new PageAdmission(PracticePageDecision.RECENTLY_SURFACED, FeedbackStopReason.NOTHING_NEW)
                    : new PageAdmission(PracticePageDecision.NO_EVIDENCE, FeedbackStopReason.NO_EVIDENCE);
        if (!pageRouter.supportsPattern(about, support))
            return new PageAdmission(PracticePageDecision.UNCORROBORATED, FeedbackStopReason.UNCORROBORATED);
        if (selection
                .previous()
                .filter(card -> card.preparedAt().isAfter(now.minus(Duration.ofDays(14))))
                .isPresent())
            return new PageAdmission(PracticePageDecision.RECENTLY_SURFACED, FeedbackStopReason.NOTHING_NEW);
        return new PageAdmission(PracticePageDecision.ADMIT, null);
    }

    public record ConversationAdmission(
            ConversationDecision decision, @Nullable FeedbackStopReason stopReason) {}

    public ConversationAdmission conversationDecision(ReviewSnapshot review, Result result) {
        if (result.getOutcome() != ResultOutcome.NOT_MET)
            throw new IllegalArgumentException("Conversation feedback requires a NOT_MET result.");
        Long developer = result.getDeveloperId();
        if (developer == null)
            return new ConversationAdmission(
                    ConversationDecision.UNATTRIBUTABLE_SUBJECT, FeedbackStopReason.PUBLIC_SUBJECT_INELIGIBLE);
        if (review.origin() == ReviewOrigin.BACKFILL)
            return new ConversationAdmission(ConversationDecision.BACKFILL_QUIET, FeedbackStopReason.BACKFILL_QUIET);
        if (gate.mode(result) == FeedbackMode.OFF)
            return new ConversationAdmission(ConversationDecision.FEEDBACK_OFF, FeedbackStopReason.FEEDBACK_OFF);
        if (!"AUTHOR".equals(role(result)))
            return new ConversationAdmission(
                    ConversationDecision.REVIEWER_DEFERRED, FeedbackStopReason.PUBLIC_SUBJECT_INELIGIBLE);
        var check = gate.evaluateComposition(review, developer, List.of(result), FeedbackDestination.CONVERSATION);
        if (!check.allowed())
            return new ConversationAdmission(ConversationDecision.GATE_REFUSED, Objects.requireNonNull(check.reason()));
        // A note reaches a person only in an answer to them, so a person whom Hephaestus cannot answer gets none.
        if (!conversation.answers(review.workspaceId(), developer))
            return new ConversationAdmission(
                    ConversationDecision.CONVERSATION_UNAVAILABLE, FeedbackStopReason.RECIPIENT_UNAVAILABLE);
        // A place or a delivery on the work does not close the conversation: each destination is judged on its own.
        return new ConversationAdmission(ConversationDecision.ADMIT, null);
    }

    private @Nullable String role(Result result) {
        Long versionId = result.getPracticeVersionId();
        return versionId == null
                ? null
                : Optional.ofNullable(practices
                                .versions(result.getWorkspaceId(), Set.of(versionId))
                                .get(versionId))
                        .map(VersionFacts::about)
                        .orElse(null);
    }

    private static FeedbackCompositionContext complete(
            Instant now,
            List<PracticePageSupport.PracticeSupport> practices,
            List<ConversationEligibility.ResultDecision> results) {
        return new FeedbackCompositionContext(
                new PracticePageSupport(PracticePageSupport.State.COMPLETE, now, practices, null),
                new ConversationEligibility(ConversationEligibility.State.COMPLETE, now, results));
    }

    private static FeedbackCompositionContext refused(Instant now, String reason) {
        return new FeedbackCompositionContext(
                new PracticePageSupport(PracticePageSupport.State.REFUSED, now, List.of(), reason),
                new ConversationEligibility(ConversationEligibility.State.REFUSED, now, List.of()));
    }
}
