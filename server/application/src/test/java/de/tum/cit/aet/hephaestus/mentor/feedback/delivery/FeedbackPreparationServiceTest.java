package de.tum.cit.aet.hephaestus.mentor.feedback.delivery;

import static de.tum.cit.aet.hephaestus.reviews.result.ResultTestFixtures.resultBuilder;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyInput;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.mentor.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackBasisRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackSupersession;
import de.tum.cit.aet.hephaestus.mentor.feedback.PreviousPracticePageFeedback;
import de.tum.cit.aet.hephaestus.mentor.feedback.TextSource;
import de.tum.cit.aet.hephaestus.mentor.spi.ConversationDecision;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackBasisInput;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackDraft;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStore;
import de.tum.cit.aet.hephaestus.mentor.spi.PracticePageDecision;
import de.tum.cit.aet.hephaestus.practices.PracticeContractFixtures;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeVersions;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.ProblemRepository;
import de.tum.cit.aet.hephaestus.reviews.result.ResultFactsQuery;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEndReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.Results;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.work.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackDestination;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.web.server.ResponseStatusException;

@Tag("unit")
class FeedbackPreparationServiceTest {
    final ReviewSnapshotQuery reviews = mock(ReviewSnapshotQuery.class);
    final ResultRepository results = mock(ResultRepository.class);
    final FeedbackBasisRepository basis = mock(FeedbackBasisRepository.class);
    final ItemDescriptorRegistry catalog = mock(ItemDescriptorRegistry.class);
    final FeedbackCompositionContextService composition = mock(FeedbackCompositionContextService.class);
    final PracticePageSupportReader support = mock(PracticePageSupportReader.class);
    final UUID reviewId = UUID.randomUUID(), resultId = UUID.randomUUID();
    final Instant now = Instant.parse("2026-10-14T00:00:00Z");
    final PracticeVersions practices = mock(PracticeVersions.class);
    final RepeatedSummaryCheck repeated = mock(RepeatedSummaryCheck.class);
    final Results holds = mock(Results.class);
    final FeedbackPreparationService service = new FeedbackPreparationService(
            reviews,
            results,
            new ResultFactsQuery(results, mock(ProblemRepository.class)),
            holds,
            basis,
            catalog,
            Clock.fixed(now, ZoneOffset.UTC),
            practices,
            repeated,
            mock(FeedbackSupersession.class),
            support,
            composition);

    @Test
    void shouldHoldTheResultOfAnotherPracticeThatTheSameCallRead() {
        var read = Set.of(resultId);
        for (var state : List.<Results.Held>of(
                new Results.Held.Deleted(), new Results.Held.Emptied(), new Results.Held.MarkedIncorrect())) {
            when(holds.hold(1, read)).thenReturn(Map.of(resultId, state));
            assertThatThrownBy(() -> service.hold(1, List.of(), read)).isInstanceOf(ResponseStatusException.class);
        }
        var ended = new Results.Held.Ended(ResultEndReason.REPLACED);
        when(holds.hold(1, read)).thenReturn(Map.of(resultId, ended));
        assertThat(service.hold(1, List.of(), read)).containsEntry(resultId, ended);
    }

    @BeforeEach
    void setup() {
        var snapshot = mock(ReviewSnapshot.class);
        var item = new ItemRef(1, 3, new ItemKind("scm.pull_request"), 42L, null, null);
        when(snapshot.item()).thenReturn(item);
        when(reviews.find(1, reviewId)).thenReturn(Optional.of(snapshot));
        var descriptor = mock(ItemDescriptor.class);
        when(descriptor.copyCapabilities()).thenReturn(Set.of(CopyCapability.SUMMARY));
        when(catalog.descriptorFor(item.kind())).thenReturn(Optional.of(descriptor));
        when(results.findByWorkspaceIdAndIdIn(1, List.of(resultId))).thenReturn(List.of(result(resultId, 3)));
        when(support.select(1, 7, 5, reviewId, now, null))
                .thenReturn(new PracticePageSupportReader.Selection(Optional.empty(), List.of(result(resultId, 3))));
        when(composition.pageDecision(any(), anyList(), any(), any()))
                .thenReturn(new FeedbackCompositionContextService.PageAdmission(PracticePageDecision.ADMIT, null));
    }

    private Result result(UUID id, long item) {
        return Result.builder()
                .id(id)
                .reviewId(reviewId)
                .workspaceId(1)
                .practiceId(5)
                .itemId(item)
                .developerId(7L)
                .outcome(ResultOutcome.NOT_MET)
                .recordedAt(now.minusSeconds(60))
                .build();
    }

    private FeedbackDraft draft(List<UUID> ids) {
        var edges = new ArrayList<FeedbackBasisInput>();
        for (var id : ids) edges.add(new FeedbackBasisInput(id, null, edges.size()));
        return new FeedbackDraft(
                FeedbackIds.practicePage(1, reviewId, 7, resultId),
                1,
                reviewId,
                null,
                7,
                FeedbackDestination.PRACTICE_PAGE,
                FeedbackState.READY,
                null,
                "Add a focused test when changing behavior.",
                edges,
                List.of(),
                Map.of(),
                null,
                null);
    }

    @ParameterizedTest
    @CsvSource({
        "true,Test this case.,",
        "false,Test this case.,REPEATS_DELIVERED_NOTE",
        "true,,REPEATS_DELIVERED_NOTE",
        "true,' ',EMPTY_AFTER_SANITIZE"
    })
    void shouldAllowTheSameDirectionOnlyForCommandsWithNotes(
            boolean command, @Nullable String text, @Nullable FeedbackStopReason reason) {
        var descriptor = mock(ItemDescriptor.class);
        when(descriptor.copyCapabilities()).thenReturn(Set.of(CopyCapability.SUMMARY, CopyCapability.LINE_NOTE));
        when(catalog.descriptorFor(any())).thenReturn(Optional.of(descriptor));
        long versionId = 8;
        // The practice is about the reviewer by now. The version that the result was checked with decides.
        var later = PracticeContractFixtures.version(9, 2, "Later title", "REVIEWER");
        when(practices.practices(1, Set.of(5L))).thenReturn(Map.of(5L, PracticeContractFixtures.practice(later)));
        when(practices.versions(1, Set.of(versionId)))
                .thenReturn(Map.of(versionId, PracticeContractFixtures.version(versionId, 1, "Tests", "AUTHOR")));
        when(results.findByWorkspaceIdAndIdIn(1, List.of(resultId)))
                .thenReturn(List.of(resultBuilder(result(resultId, 3))
                        .practiceVersionId(versionId)
                        .build()));
        when(reviews.requestedByComment(1, reviewId, 3)).thenReturn(command);
        String body = "See the review notes on the changed files.";
        when(repeated.repeats(1, 3, 7, body)).thenReturn(true);
        var summary = new FeedbackCopyInput(
                UUID.randomUUID(), FeedbackCopyKind.SUMMARY, 0, null, null, null, null, null, "summary");
        var note = new FeedbackCopyInput(
                UUID.randomUUID(), FeedbackCopyKind.LINE_NOTE, 1, text, "A.java", 1, 1, null, "line");
        var draft = new FeedbackDraft(
                FeedbackIds.onWork(1, reviewId, 7),
                1,
                reviewId,
                3L,
                7,
                FeedbackDestination.ON_WORK,
                FeedbackState.READY,
                null,
                body,
                List.of(new FeedbackBasisInput(resultId, null, 0)),
                text == null ? List.of(summary) : List.of(summary, note),
                Map.of(),
                null,
                null);

        var prepared = service.prepare(draft, Optional.empty()).draft();
        assertThat(prepared.state()).isEqualTo(reason == null ? FeedbackState.READY : FeedbackState.WITHHELD);
        assertThat(prepared.stopReason()).isEqualTo(reason);
    }

    @Test
    void shouldBindOnlyServerSelectedDistinctProblemWorkToARecurringCard() {
        UUID previous = UUID.randomUUID();
        when(support.select(1, 7, 5, reviewId, now, null))
                .thenReturn(new PracticePageSupportReader.Selection(
                        Optional.empty(), List.of(result(resultId, 3), result(previous, 4))));
        var prepared =
                service.prepare(draft(List.of(resultId)), Optional.empty()).draft();
        assertThat(prepared.state()).isEqualTo(FeedbackState.READY);
        assertThat(prepared.itemId()).isNull();
        assertThat(prepared.basis()).extracting(FeedbackBasisInput::resultId).containsExactly(resultId, previous);
    }

    @Test
    void shouldKeepAnsweredHistoryInTheBasisAndOmitItFromTheCardsEvidence() {
        UUID answered = UUID.randomUUID(), visible = UUID.randomUUID();
        when(support.select(1, 7, 5, reviewId, now, null))
                .thenReturn(new PracticePageSupportReader.Selection(
                        Optional.empty(), List.of(result(resultId, 3), result(answered, 4), result(visible, 5))));
        var window = new FeedbackStore.PageAnswerWindow(Set.of(resultId, visible));

        var prepared = service.prepare(draft(List.of(resultId)), Optional.empty(), false, window);
        assertThat(prepared.draft().state()).isEqualTo(FeedbackState.READY);
        assertThat(prepared.draft().basis())
                .extracting(FeedbackBasisInput::resultId)
                .containsExactly(resultId, answered, visible);
        assertThat(prepared.omittedEvidenceOrdinals()).containsExactly(1);
    }

    @Test
    void shouldWithholdAnUncorroboratedPatternWithoutClaimingMissingCapture() {
        doReturn(new FeedbackCompositionContextService.PageAdmission(
                        PracticePageDecision.UNCORROBORATED, FeedbackStopReason.UNCORROBORATED))
                .when(composition)
                .pageDecision(any(), anyList(), any(), any());
        var prepared =
                service.prepare(draft(List.of(resultId)), Optional.empty()).draft();
        assertThat(prepared.state()).isEqualTo(FeedbackState.WITHHELD);
        assertThat(prepared.stopReason()).isEqualTo(FeedbackStopReason.UNCORROBORATED);
    }

    /** The selection left the cited result out. Its mark or its end is the reason, unless another one has nothing to do with it. */
    @ParameterizedTest
    @CsvSource({
        "ADMIT,,MARK,RESULT_MARKED_INCORRECT",
        "ADMIT,,END,REVIEWED_VERSION_CHANGED",
        "ADMIT,,NONE,EVIDENCE_NOT_PERMITTED",
        "UNCORROBORATED,UNCORROBORATED,MARK,RESULT_MARKED_INCORRECT",
        "UNCORROBORATED,UNCORROBORATED,END,REVIEWED_VERSION_CHANGED",
        "UNCORROBORATED,UNCORROBORATED,NONE,UNCORROBORATED",
        "RECENTLY_SURFACED,NOTHING_NEW,MARK,NOTHING_NEW",
        "GATE_REFUSED,NO_AI,MARK,NO_AI"
    })
    void shouldNameTheFallOfACitedResultThatTheSelectionLeftOut(
            PracticePageDecision decision,
            @Nullable FeedbackStopReason decided,
            String fall,
            FeedbackStopReason expected) {
        when(composition.pageDecision(any(), anyList(), any(), any()))
                .thenReturn(new FeedbackCompositionContextService.PageAdmission(decision, decided));

        var selection = new PracticePageSupportReader.Selection(
                Optional.empty(), List.of(result(UUID.randomUUID(), 4), result(UUID.randomUUID(), 5)));

        assertThat(prepared(draft(List.of(resultId)), selection, fall))
                .returns(FeedbackState.WITHHELD, FeedbackDraft::state)
                .returns(expected, FeedbackDraft::stopReason);
    }

    /** The selection takes no result from before the previous card closed, so there the mark takes nothing away. */
    @ParameterizedTest
    @CsvSource({"120,RESULT_MARKED_INCORRECT", "30,NOTHING_NEW"})
    void shouldNameTheMarkOnlyOfAResultFromAfterThePreviousCard(int closedSecondsAgo, FeedbackStopReason expected) {
        when(composition.pageDecision(any(), anyList(), any(), any()))
                .thenReturn(new FeedbackCompositionContextService.PageAdmission(
                        PracticePageDecision.RECENTLY_SURFACED, FeedbackStopReason.NOTHING_NEW));
        var previous = new PreviousPracticePageFeedback.Previous(
                UUID.randomUUID(), now.minusSeconds(300), now.minusSeconds(closedSecondsAgo), false);
        var selection = new PracticePageSupportReader.Selection(Optional.of(previous), List.of());

        assertThat(prepared(draft(List.of(resultId)), selection, "MARK").stopReason())
                .isEqualTo(expected);
    }

    /** The removal of a mark makes the feedback ready that names the mark, and this one has no text to show. */
    @ParameterizedTest
    @CsvSource({
        "PRACTICE_PAGE,ADMIT,",
        "PRACTICE_PAGE,GATE_REFUSED,RESULT_MARKED_INCORRECT",
        "CONVERSATION,GATE_REFUSED,RESULT_MARKED_INCORRECT"
    })
    void shouldKeepTheReasonOfFeedbackThatWasWithheldBeforeItsResultWasMarked(
            FeedbackDestination destination, PracticePageDecision decision, @Nullable FeedbackStopReason decided) {
        when(composition.pageDecision(any(), anyList(), any(), any()))
                .thenReturn(new FeedbackCompositionContextService.PageAdmission(decision, decided));
        when(composition.conversationDecision(any(), any()))
                .thenReturn(new FeedbackCompositionContextService.ConversationAdmission(
                        ConversationDecision.GATE_REFUSED, FeedbackStopReason.RESULT_MARKED_INCORRECT));

        assertThat(preparedWithheld(destination, FeedbackStopReason.COMPOSER_WITHHELD, "MARK"))
                .returns(FeedbackState.WITHHELD, FeedbackDraft::state)
                .returns(FeedbackStopReason.COMPOSER_WITHHELD, FeedbackDraft::stopReason);
    }

    /** A destination that no decision reached is withheld as not composed, and its routing is read again here. */
    @ParameterizedTest
    @EnumSource(names = {"PRACTICE_PAGE", "CONVERSATION"})
    void shouldNameTheRoutingOfADestinationThatWasNotComposed(FeedbackDestination destination) {
        when(composition.pageDecision(any(), anyList(), any(), any()))
                .thenReturn(new FeedbackCompositionContextService.PageAdmission(
                        PracticePageDecision.FEEDBACK_OFF, FeedbackStopReason.FEEDBACK_OFF));
        when(composition.conversationDecision(any(), any()))
                .thenReturn(new FeedbackCompositionContextService.ConversationAdmission(
                        ConversationDecision.FEEDBACK_OFF, FeedbackStopReason.FEEDBACK_OFF));

        assertThat(preparedWithheld(destination, FeedbackStopReason.NOT_COMPOSED, "NONE"))
                .returns(FeedbackState.WITHHELD, FeedbackDraft::state)
                .returns(FeedbackStopReason.FEEDBACK_OFF, FeedbackDraft::stopReason);
    }

    private FeedbackDraft preparedWithheld(FeedbackDestination destination, FeedbackStopReason own, String fall) {
        var ready = draft(List.of(resultId));
        var withheld = new FeedbackDraft(
                ready.id(),
                ready.workspaceId(),
                ready.reviewId(),
                null,
                ready.developerId(),
                destination,
                FeedbackState.WITHHELD,
                own,
                null,
                ready.basis(),
                List.of(),
                Map.of(),
                null,
                null);
        return prepared(
                withheld,
                new PracticePageSupportReader.Selection(Optional.empty(), List.of(result(UUID.randomUUID(), 4))),
                fall);
    }

    private FeedbackDraft prepared(FeedbackDraft draft, PracticePageSupportReader.Selection selection, String fall) {
        when(support.select(1, 7, 5, reviewId, now, null)).thenReturn(selection);
        Results.Held held = switch (fall) {
            case "MARK" -> new Results.Held.MarkedIncorrect();
            case "END" -> new Results.Held.Ended(ResultEndReason.WORK_CHANGED);
            default -> new Results.Held.Stands();
        };
        return service.prepare(service.proposal(draft, false), Map.of(resultId, held), Optional.empty(), false, null)
                .draft();
    }

    @Test
    void shouldRejectCallerChosenHistoricalIdsBeforePreparingAnyFeedback() {
        UUID historical = UUID.randomUUID();
        var older =
                resultBuilder(result(historical, 4)).reviewId(UUID.randomUUID()).build();
        when(results.findByWorkspaceIdAndIdIn(1, List.of(resultId, historical)))
                .thenReturn(List.of(result(resultId, 3), older));
        assertThatThrownBy(() -> service.prepare(draft(List.of(resultId, historical)), Optional.empty()))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void shouldAcceptExactlyTheAuthorizedHistoricalBasisAndRecheckItAtPreparation() {
        UUID historical = UUID.randomUUID();
        var current = result(resultId, 3);
        var older =
                resultBuilder(result(historical, 4)).reviewId(UUID.randomUUID()).build();
        when(results.findByWorkspaceIdAndIdIn(1, List.of(resultId, historical))).thenReturn(List.of(current, older));
        when(support.select(1, 7, 5, reviewId, now, null))
                .thenReturn(new PracticePageSupportReader.Selection(Optional.empty(), List.of(current, older)));
        assertThat(service.prepare(draft(List.of(resultId, historical)), Optional.empty())
                        .draft()
                        .state())
                .isEqualTo(FeedbackState.READY);
        when(support.select(1, 7, 5, reviewId, now, null))
                .thenReturn(new PracticePageSupportReader.Selection(Optional.empty(), List.of(current)));
        assertThatThrownBy(() -> service.prepare(draft(List.of(resultId, historical)), Optional.empty()))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void shouldReplayTheFrozenCardBasisInsteadOfAddingNewHistory() {
        UUID retained = UUID.randomUUID();
        var stored = Feedback.builder().id(draft(List.of(resultId)).id()).build();
        when(basis.findByWorkspaceIdAndFeedbackIdOrderByOrdinalAscIdAsc(1, stored.getId()))
                .thenReturn(List.of(
                        TextSource.builder().resultId(resultId).build(),
                        TextSource.builder().resultId(retained).build()));
        when(results.findByWorkspaceIdAndIdIn(1, List.of(resultId, retained)))
                .thenReturn(List.of(result(resultId, 3), result(retained, 4)));
        var prepared =
                service.prepare(draft(List.of(resultId)), Optional.of(stored)).draft();
        assertThat(prepared.basis()).extracting(FeedbackBasisInput::resultId).containsExactly(resultId, retained);
        verify(support, never()).select(anyLong(), anyLong(), anyLong(), any(), any(), nullable(Instant.class));
    }

    @Test
    void shouldRecordTheSameGateReasonAtPagePreparation() {
        doReturn(new FeedbackCompositionContextService.PageAdmission(
                        PracticePageDecision.GATE_REFUSED, FeedbackStopReason.NO_AI))
                .when(composition)
                .pageDecision(any(), anyList(), any(), any());
        assertThat(service.prepare(draft(List.of(resultId)), Optional.empty())
                        .draft()
                        .stopReason())
                .isEqualTo(FeedbackStopReason.NO_AI);
    }

    @Test
    void shouldKeepTheExactProblemBasisThatCompositionSupplied() {
        UUID communicatedId = UUID.randomUUID();
        var original = draft(List.of(resultId));
        var exact = new FeedbackDraft(
                original.id(),
                original.workspaceId(),
                original.reviewId(),
                null,
                original.developerId(),
                original.destination(),
                original.state(),
                null,
                original.body(),
                List.of(new FeedbackBasisInput(resultId, communicatedId, 0)),
                List.of(),
                Map.of(),
                null,
                null);
        var prepared = service.prepare(exact, Optional.empty()).draft();
        assertThat(prepared.state()).isEqualTo(FeedbackState.READY);
        assertThat(prepared.basis()).containsExactly(new FeedbackBasisInput(resultId, communicatedId, 0));
    }
}
