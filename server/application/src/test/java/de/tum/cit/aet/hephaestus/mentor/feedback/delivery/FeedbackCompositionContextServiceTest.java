package de.tum.cit.aet.hephaestus.mentor.feedback.delivery;

import static de.tum.cit.aet.hephaestus.reviews.result.ResultTestFixtures.resultBuilder;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackGate;
import de.tum.cit.aet.hephaestus.mentor.feedback.PreviousPracticePageFeedback;
import de.tum.cit.aet.hephaestus.mentor.spi.ConversationDecision;
import de.tum.cit.aet.hephaestus.mentor.spi.ConversationEligibility;
import de.tum.cit.aet.hephaestus.mentor.spi.ConversationReadinessQuery;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheck;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.mentor.spi.PracticePageDecision;
import de.tum.cit.aet.hephaestus.mentor.spi.PracticePageSupport;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.Practices;
import de.tum.cit.aet.hephaestus.practices.contract.VersionFacts;
import de.tum.cit.aet.hephaestus.practices.version.PracticeContractFixtures;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.AnsweredProblems;
import de.tum.cit.aet.hephaestus.reviews.spi.PinnedPractice;
import de.tum.cit.aet.hephaestus.reviews.spi.ProblemHistoryEntry;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultHistoryEntry;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultHistoryQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

@Tag("unit")
class FeedbackCompositionContextServiceTest {
    final ReviewSnapshotQuery reviews = mock(ReviewSnapshotQuery.class);
    final ResultRepository results = mock(ResultRepository.class);
    final Practices practices = mock(Practices.class);
    final PracticePageSupportReader support = mock(PracticePageSupportReader.class);
    final FeedbackGate gate = mock(FeedbackGate.class);
    final ResultHistoryQuery history = mock(ResultHistoryQuery.class);
    final ConversationReadinessQuery conversation = mock(ConversationReadinessQuery.class);
    final AnsweredProblems answers = mock(AnsweredProblems.class);
    final ProductItemQuery items = mock(ProductItemQuery.class);
    final Instant now = Instant.parse("2026-10-14T00:00:00Z");
    final UUID reviewId = UUID.randomUUID();
    final Result current = result(3, reviewId), historical = result(4, UUID.randomUUID());
    final ReviewSnapshot snapshot = mock(ReviewSnapshot.class);
    final ItemRef item = new ItemRef(1, 3, new ItemKind("scm.pull_request"), 42L, null, null);
    final PinnedPractice pin = mock(PinnedPractice.class);
    final VersionFacts version = PracticeContractFixtures.version(8, 1, "Focused tests", "AUTHOR");
    final FeedbackCompositionContextService service = new FeedbackCompositionContextService(
            reviews,
            results,
            practices,
            support,
            new PracticePageFeedbackRouter(),
            new PracticePageAdmission(reviews, practices, support, new PracticePageFeedbackRouter(), gate),
            gate,
            history,
            conversation,
            answers,
            items,
            Clock.fixed(now, ZoneOffset.UTC));

    @BeforeEach
    void setup() {
        when(snapshot.id()).thenReturn(reviewId);
        when(snapshot.workspaceId()).thenReturn(1L);
        when(snapshot.kind()).thenReturn(ReviewKind.ITEM);
        when(snapshot.origin()).thenReturn(ReviewOrigin.EVENT);
        when(snapshot.item()).thenReturn(item);
        when(pin.practiceId()).thenReturn(5L);
        when(snapshot.practices()).thenReturn(List.of(pin));
        when(reviews.find(1, reviewId)).thenReturn(Optional.of(snapshot));
        when(reviews.find(1, historical.getReviewId())).thenReturn(Optional.of(snapshot));
        when(results.findByWorkspaceIdAndIdIn(1, List.of(current.getId()))).thenReturn(List.of(current));
        when(practices.practices(1, Set.of(5L))).thenReturn(Map.of(5L, PracticeContractFixtures.practice(version)));
        when(practices.versions(1, Set.of(8L))).thenReturn(Map.of(8L, version));
        var check = mock(FeedbackCheck.class);
        when(check.allowed()).thenReturn(true);
        when(gate.evaluateComposition(any(), anyLong(), anyList(), any())).thenReturn(check);
        when(gate.mode(any())).thenReturn(FeedbackMode.AUTOMATIC);
        when(conversation.answers(1, 7)).thenReturn(true);
        when(support.select(1, 7, 5, reviewId, now, null))
                .thenReturn(new PracticePageSupportReader.Selection(Optional.empty(), List.of(current, historical)));
        when(support.select(1, 7, 5, reviewId, now, now))
                .thenReturn(new PracticePageSupportReader.Selection(Optional.empty(), List.of(current, historical)));
    }

    private Result result(long itemId, UUID review) {
        return Result.builder()
                .id(UUID.randomUUID())
                .workspaceId(1)
                .reviewId(review)
                .practiceId(5)
                .practiceVersionId(8L)
                .itemId(itemId)
                .developerId(7L)
                .outcome(ResultOutcome.NOT_MET)
                .summary("Add a focused test.")
                .recordedAt(now.minusSeconds(60))
                .build();
    }

    private ResultHistoryEntry authorizeHistory(Result row) {
        var entry = mock(ResultHistoryEntry.class);
        when(entry.resultId()).thenReturn(row.getId());
        when(entry.developerAccountId()).thenReturn(7L);
        when(entry.practiceId()).thenReturn(5L);
        when(entry.itemId()).thenReturn(row.getItemId());
        when(entry.itemKind()).thenReturn("scm.pull_request");
        when(entry.outcome()).thenReturn(ResultOutcome.NOT_MET);
        when(entry.origin()).thenReturn(ReviewOrigin.EVENT);
        when(entry.summary()).thenReturn(row.getSummary());
        when(entry.recordedAt()).thenReturn(row.getRecordedAt());
        when(entry.copyAuthorityComplete()).thenReturn(true);
        when(history.find(1, row.getId(), 7, SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW))
                .thenReturn(Optional.of(entry));
        return entry;
    }

    @Test
    void shouldExposeOnlyAuthorizedCurrentDistinctWorkAndRouteConversation() {
        authorizeHistory(current);
        authorizeHistory(historical);
        var read = service.read(1, reviewId, List.of(current.getId()));
        var page = Objects.requireNonNull(read.practicePageSupport());
        assertThat(page.state()).isEqualTo(PracticePageSupport.State.COMPLETE);
        assertThat(page.readAt()).isEqualTo(now);
        assertThat(page.practices().getFirst().decision()).isEqualTo(PracticePageDecision.ADMIT);
        assertThat(page.practices().getFirst().occurrences())
                .extracting(PracticePageSupport.Occurrence::resultId)
                .containsExactly(current.getId(), historical.getId());
        assertThat(Objects.requireNonNull(read.conversationEligibility())
                        .results()
                        .getFirst()
                        .decision())
                .isEqualTo(ConversationDecision.ADMIT);
    }

    @ParameterizedTest
    @EnumSource(
            value = FeedbackStopReason.class,
            names = {"NO_AI", "PERSON_SUPPRESSED", "WORKSPACE_DELIVERY_PAUSED"})
    void shouldPreserveTheGateRefusalInsteadOfClaimingMissingEvidence(FeedbackStopReason reason) {
        var refusal = mock(FeedbackCheck.class);
        when(refusal.reason()).thenReturn(reason);
        when(gate.evaluateComposition(snapshot, 7, List.of(current, historical), FeedbackDestination.PRACTICE_PAGE))
                .thenReturn(refusal);
        var page = Objects.requireNonNull(
                service.read(1, reviewId, List.of(current.getId())).practicePageSupport());
        assertThat(page.practices().getFirst().decision()).isEqualTo(PracticePageDecision.GATE_REFUSED);
        assertThat(page.practices().getFirst().stopReason()).isEqualTo(reason);
        assertThat(page.practices().getFirst().occurrences()).isEmpty();
        verifyNoInteractions(history);
    }

    @Test
    void shouldCloseBothAdmittedPrivateRoutesWhenThePlanHasNoUnansweredProblem() {
        authorizeHistory(current);
        authorizeHistory(historical);
        var read = service.read(1, reviewId, List.of(current.getId()), Set.of(current.getId()), now);

        var page =
                Objects.requireNonNull(read.practicePageSupport()).practices().getFirst();
        assertThat(page.decision()).isEqualTo(PracticePageDecision.RECENTLY_SURFACED);
        assertThat(page.occurrences()).isEmpty();
        assertThat(Objects.requireNonNull(read.conversationEligibility())
                        .results()
                        .getFirst()
                        .decision())
                .isEqualTo(ConversationDecision.GATE_REFUSED);
        assertThat(read.nothingNew())
                .containsOnlyKeys(FeedbackDestination.PRACTICE_PAGE, FeedbackDestination.CONVERSATION);
        assertThat(read.nothingNew().values()).allSatisfy(ids -> assertThat(ids).containsExactly(current.getId()));
    }

    @Test
    void shouldReportUnavailableRoutingEvenForAnAnsweredPractice() {
        authorizeHistory(current);
        var ids = List.of(current.getId());
        var unanswered = service.read(1, reviewId, ids, Set.of(), now);
        var answered = service.read(1, reviewId, ids, Set.copyOf(ids), now);
        assertThat(answered.practicePageSupport()).isEqualTo(unanswered.practicePageSupport());
        assertThat(Objects.requireNonNull(answered.practicePageSupport()).state())
                .isEqualTo(PracticePageSupport.State.UNAVAILABLE);
        assertThat(answered.nothingNew()).doesNotContainKey(FeedbackDestination.PRACTICE_PAGE);
    }

    @Test
    void shouldLeaveAnsweredOccurrencesOutOfThePracticePageHistory() {
        authorizeHistory(current);
        var past = authorizeHistory(historical);
        var other = result(5, UUID.randomUUID());
        authorizeHistory(other);
        var problem = mock(ProblemHistoryEntry.class);
        UUID problemId = UUID.randomUUID();
        when(problem.problemId()).thenReturn(problemId);
        when(past.problems()).thenReturn(List.of(problem));
        when(answers.answered(1, 7, List.of(problemId), now, reviewId)).thenReturn(Set.of(problemId));
        when(support.select(1, 7, 5, reviewId, now, now))
                .thenReturn(
                        new PracticePageSupportReader.Selection(Optional.empty(), List.of(current, historical, other)));

        var page = Objects.requireNonNull(service.read(1, reviewId, List.of(current.getId()), Set.of(), now)
                .practicePageSupport());
        assertThat(page.practices().getFirst().occurrences())
                .extracting(PracticePageSupport.Occurrence::resultId)
                .containsExactly(current.getId(), other.getId());
    }

    @Test
    void shouldReportNoEvidenceOnlyWhenTheAuthorizedSelectionIsEmpty() {
        when(support.select(1, 7, 5, reviewId, now, null))
                .thenReturn(new PracticePageSupportReader.Selection(Optional.empty(), List.of()));
        var page = Objects.requireNonNull(
                service.read(1, reviewId, List.of(current.getId())).practicePageSupport());
        assertThat(page.practices().getFirst().decision()).isEqualTo(PracticePageDecision.NO_EVIDENCE);
        assertThat(page.practices().getFirst().stopReason()).isEqualTo(FeedbackStopReason.NO_EVIDENCE);
    }

    @Test
    void shouldReportNothingNewWhenThePreviousCardAlreadyCoveredTheResult() {
        // The card was prepared after the result was recorded, so support that starts where it left off is empty.
        var previous = new PreviousPracticePageFeedback.Previous(UUID.randomUUID(), now.minusSeconds(30), null, false);
        when(support.select(1, 7, 5, reviewId, now, null))
                .thenReturn(new PracticePageSupportReader.Selection(Optional.of(previous), List.of()));
        var read = service.read(1, reviewId, List.of(current.getId()));
        var page = Objects.requireNonNull(read.practicePageSupport());
        assertThat(page.practices().getFirst().decision()).isEqualTo(PracticePageDecision.RECENTLY_SURFACED);
        assertThat(page.practices().getFirst().stopReason()).isEqualTo(FeedbackStopReason.NOTHING_NEW);
        assertThat(read.nothingNew()).containsEntry(FeedbackDestination.PRACTICE_PAGE, List.of(current.getId()));
    }

    @Test
    void shouldReportNoEvidenceWhenThePreviousCardPredatesTheResult() {
        var previous = new PreviousPracticePageFeedback.Previous(
                UUID.randomUUID(), now.minusSeconds(7200), now.minusSeconds(3600), false);
        when(support.select(1, 7, 5, reviewId, now, null))
                .thenReturn(new PracticePageSupportReader.Selection(Optional.of(previous), List.of()));
        var page = Objects.requireNonNull(
                service.read(1, reviewId, List.of(current.getId())).practicePageSupport());
        assertThat(page.practices().getFirst().decision()).isEqualTo(PracticePageDecision.NO_EVIDENCE);
        assertThat(page.practices().getFirst().stopReason()).isEqualTo(FeedbackStopReason.NO_EVIDENCE);
    }

    @Test
    void shouldCopyNoPartialPatternWhenHistoryCustodyIsUnavailable() {
        authorizeHistory(current);
        var page = Objects.requireNonNull(
                service.read(1, reviewId, List.of(current.getId())).practicePageSupport());
        assertThat(page.state()).isEqualTo(PracticePageSupport.State.UNAVAILABLE);
        assertThat(page.refusal()).isEqualTo("HISTORY_UNAVAILABLE");
        assertThat(page.practices()).isEmpty();
    }

    /** An unavailable route hands the composition on. A decision would withhold feedback for a refusal that passes. */
    @Test
    void shouldLeaveBothRoutesOpenWhileTheToolRefusesTheReviewedWork() {
        authorizeHistory(current);
        authorizeHistory(historical);
        when(items.refusedForNow(item)).thenReturn(true);
        var unread = mock(FeedbackCheck.class);
        when(unread.reason()).thenReturn(FeedbackStopReason.UNCORROBORATED);
        when(gate.evaluateComposition(any(), anyLong(), anyList(), any())).thenReturn(unread);

        var read = service.read(1, reviewId, List.of(current.getId()));

        var page = Objects.requireNonNull(read.practicePageSupport());
        assertThat(page.state()).isEqualTo(PracticePageSupport.State.UNAVAILABLE);
        assertThat(page.practices()).isEmpty();
        var conversations = Objects.requireNonNull(read.conversationEligibility());
        assertThat(conversations.state()).isEqualTo(ConversationEligibility.State.UNAVAILABLE);
        assertThat(conversations.results()).isEmpty();
        assertThat(read.nothingNew()).isEmpty();
    }

    @Test
    void shouldRequireOneAttributedDeveloperAndRejectForeignReviewIds() {
        var unattributed = resultBuilder(current).developerId(null).build();
        when(results.findByWorkspaceIdAndIdIn(1, List.of(current.getId()))).thenReturn(List.of(unattributed));
        assertThat(Objects.requireNonNull(service.read(1, reviewId, List.of(current.getId()))
                                .practicePageSupport())
                        .state())
                .isEqualTo(PracticePageSupport.State.UNAVAILABLE);
        var foreign = resultBuilder(current).reviewId(UUID.randomUUID()).build();
        when(results.findByWorkspaceIdAndIdIn(1, List.of(current.getId()))).thenReturn(List.of(foreign));
        assertThatThrownBy(() -> service.read(1, reviewId, List.of(current.getId())))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(history, conversation);
    }

    /** A note comes only in an answer to the person. One who never chose gets no answer, so no note waits for them. */
    @Test
    void shouldReportTheConversationUnavailableWhenHephaestusCannotAnswerThePerson() {
        when(conversation.isReady(1)).thenReturn(true);
        when(conversation.answers(1, 7)).thenReturn(false);
        assertThat(service.conversationDecision(snapshot, current))
                .isEqualTo(new FeedbackCompositionContextService.ConversationAdmission(
                        ConversationDecision.CONVERSATION_UNAVAILABLE, FeedbackStopReason.RECIPIENT_UNAVAILABLE));
    }

    @Test
    void shouldKeepABackfillQuietWhenTheReviewIsABackfill() {
        when(snapshot.origin()).thenReturn(ReviewOrigin.BACKFILL);
        assertThat(service.conversationDecision(snapshot, current))
                .isEqualTo(new FeedbackCompositionContextService.ConversationAdmission(
                        ConversationDecision.BACKFILL_QUIET, FeedbackStopReason.BACKFILL_QUIET));
    }

    @Test
    void shouldReportFeedbackOffWhenTheResultsFeedbackModeIsOff() {
        when(gate.mode(current)).thenReturn(FeedbackMode.OFF);
        assertThat(service.conversationDecision(snapshot, current))
                .isEqualTo(new FeedbackCompositionContextService.ConversationAdmission(
                        ConversationDecision.FEEDBACK_OFF, FeedbackStopReason.FEEDBACK_OFF));
    }

    @Test
    void shouldDecideByTheCheckedVersionAfterThePracticeChanged() {
        authorizeHistory(current);
        authorizeHistory(historical);
        var later = PracticeContractFixtures.version(9, 2, "Later title", "REVIEWER");
        when(practices.practices(1, Set.of(5L))).thenReturn(Map.of(5L, PracticeContractFixtures.practice(later)));

        var page = Objects.requireNonNull(
                service.read(1, reviewId, List.of(current.getId())).practicePageSupport());

        assertThat(page.practices().getFirst().practiceSlug()).isEqualTo("focused-tests");
        assertThat(service.conversationDecision(snapshot, current).decision()).isEqualTo(ConversationDecision.ADMIT);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ASSIGNEE", "MERGER", "REVIEWER"})
    void shouldAdmitConversationForEachAttributableRole(String role) {
        when(practices.versions(1, Set.of(8L)))
                .thenReturn(Map.of(8L, PracticeContractFixtures.version(8, 1, "Focused tests", role)));
        assertThat(service.conversationDecision(snapshot, current))
                .isEqualTo(
                        new FeedbackCompositionContextService.ConversationAdmission(ConversationDecision.ADMIT, null));
    }

    @Test
    void shouldAdmitConversationWhenItsOwnRoutePermitsIt() {
        // The decision reads no anchor or delivery on the work; the persisted case proves a posted summary.
        assertThat(service.conversationDecision(snapshot, current))
                .isEqualTo(
                        new FeedbackCompositionContextService.ConversationAdmission(ConversationDecision.ADMIT, null));
    }

    @ParameterizedTest
    @EnumSource(
            value = FeedbackStopReason.class,
            names = {"NO_AI", "PERSON_SUPPRESSED", "WORKSPACE_DELIVERY_PAUSED"})
    void shouldKeepTheConversationGateRefusalWhenTheGateRefuses(FeedbackStopReason reason) {
        var refusal = mock(FeedbackCheck.class);
        when(refusal.reason()).thenReturn(reason);
        when(gate.evaluateComposition(snapshot, 7, List.of(current), FeedbackDestination.CONVERSATION))
                .thenReturn(refusal);
        assertThat(service.conversationDecision(snapshot, current))
                .isEqualTo(new FeedbackCompositionContextService.ConversationAdmission(
                        ConversationDecision.GATE_REFUSED, reason));
    }

    @Test
    void shouldKeepARecentlySurfacedPracticeQuietWithoutCopyingWords() {
        var previous =
                new PreviousPracticePageFeedback.Previous(UUID.randomUUID(), now.minusSeconds(3600), null, false);
        when(support.select(1, 7, 5, reviewId, now, null))
                .thenReturn(
                        new PracticePageSupportReader.Selection(Optional.of(previous), List.of(current, historical)));
        var page = Objects.requireNonNull(
                service.read(1, reviewId, List.of(current.getId())).practicePageSupport());
        assertThat(page.practices().getFirst().decision()).isEqualTo(PracticePageDecision.RECENTLY_SURFACED);
        assertThat(page.practices().getFirst().occurrences()).isEmpty();
        verifyNoInteractions(history);
    }

    @Test
    void shouldKeepConsentWithholdingWhenTheSupportReaderReturnsNoWords() {
        when(support.select(1, 7, 5, reviewId, now, null))
                .thenReturn(new PracticePageSupportReader.Selection(Optional.empty(), List.of()));
        var refusal = mock(FeedbackCheck.class);
        when(refusal.reason()).thenReturn(FeedbackStopReason.NO_AI);
        when(gate.evaluateComposition(snapshot, 7, List.of(current), FeedbackDestination.PRACTICE_PAGE))
                .thenReturn(refusal);
        var page = Objects.requireNonNull(
                service.read(1, reviewId, List.of(current.getId())).practicePageSupport());
        assertThat(page.practices().getFirst().decision()).isEqualTo(PracticePageDecision.GATE_REFUSED);
        assertThat(page.practices().getFirst().stopReason()).isEqualTo(FeedbackStopReason.NO_AI);
        assertThat(page.practices().getFirst().occurrences()).isEmpty();
        verifyNoInteractions(history);
    }
}
