package de.tum.cit.aet.hephaestus.reviews.handler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.agentruns.context.HistoryCopies;
import de.tum.cit.aet.hephaestus.agentruns.context.HistoryCopy;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackAnchor;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.mentor.feedback.text.ComposedFeedback;
import de.tum.cit.aet.hephaestus.mentor.feedback.text.FeedbackTextRefusedException;
import de.tum.cit.aet.hephaestus.mentor.handler.AdmittedResultProjectionService;
import de.tum.cit.aet.hephaestus.mentor.handler.CompositionRecords;
import de.tum.cit.aet.hephaestus.mentor.handler.FeedbackCompositionService;
import de.tum.cit.aet.hephaestus.mentor.handler.composition.FeedbackPackage;
import de.tum.cit.aet.hephaestus.mentor.spi.ConversationDecision;
import de.tum.cit.aet.hephaestus.mentor.spi.ConversationEligibility;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCompositionContext;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCompositionTrace;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackHistoryEntry;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackHistoryQuery;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackRepair;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStore;
import de.tum.cit.aet.hephaestus.mentor.spi.PracticePageDecision;
import de.tum.cit.aet.hephaestus.mentor.spi.PracticePageSupport;
import de.tum.cit.aet.hephaestus.mentor.spi.PreparedReviewQuery;
import de.tum.cit.aet.hephaestus.mentor.spi.PrivateFeedbackHistory;
import de.tum.cit.aet.hephaestus.mentor.spi.PrivateFeedbackProgress;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedProblemSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.spi.HostCoverage;
import de.tum.cit.aet.hephaestus.reviews.spi.ProblemCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEvidence;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultHistoryEntry;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultHistoryQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.api.ItemRefDTO;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;

class FeedbackCompositionSupportTest extends BaseUnitTest {
    private static final Instant AT = Instant.parse("2026-11-07T10:00:00Z");
    private final FeedbackStore feedback = mock(FeedbackStore.class);
    private final ResultHistoryQuery history = mock(ResultHistoryQuery.class);
    private final HistoryCopies copies = mock(HistoryCopies.class);
    private final ProductReferenceQuery references = mock(ProductReferenceQuery.class);
    private final FeedbackHistoryQuery feedbackHistory = mock(FeedbackHistoryQuery.class);
    private final FeedbackCompositionService composition = new FeedbackCompositionService(
            feedback,
            mock(PreparedReviewQuery.class),
            mock(CompositionRecords.class),
            history,
            copies,
            feedbackHistory,
            mock(FeedbackRepair.class),
            references);
    private final ReviewJob job = RuntimeReviewTestData.job();
    private final ResultHistoryEntry current = result(42), earlier = spy(result(84));
    private final List<AdmittedResultSnapshot> admitted = List.of(new AdmittedResultSnapshot(
            current.resultId(),
            new ResultCandidate(
                    11,
                    21,
                    42,
                    "v1",
                    5L,
                    ResultOutcome.NOT_MET,
                    "View owns I/O",
                    "The view decodes data.",
                    new ResultEvidence(List.of(), null, null, List.of()),
                    null,
                    new HostCoverage(true, List.of(), 0, 0, 0, List.of()),
                    List.of()),
            List.of()));
    private final ConversationEligibility conversation = new ConversationEligibility(
            ConversationEligibility.State.COMPLETE,
            AT,
            List.of(new ConversationEligibility.ResultDecision(current.resultId(), ConversationDecision.ADMIT, null)));

    @BeforeEach
    void setup() {
        var page = new PracticePageSupport(
                PracticePageSupport.State.COMPLETE,
                AT,
                List.of(new PracticePageSupport.PracticeSupport(
                        "view-io",
                        PracticePageDecision.ADMIT,
                        null,
                        List.of(occurrence(current), occurrence(earlier)))),
                null);
        when(feedback.compositionContext(1, job.getReviewId(), List.of(current.resultId())))
                .thenReturn(new FeedbackCompositionContext(page, conversation));
        when(feedback.compositionContext(1, job.getReviewId(), List.of(current.resultId()), Set.of(), AT))
                .thenReturn(new FeedbackCompositionContext(page, conversation));
        for (var row : List.of(current, earlier)) {
            when(history.find(1, row.resultId(), 5, SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW))
                    .thenReturn(Optional.of(row));
        }
    }

    @Test
    void shouldExposeTheAuthorizedOlderWorkThroughThePageSupportWireContract() {
        when(references.modelItems(1, List.of(42L, 84L)))
                .thenReturn(Map.of(42L, item(42, "Current menu work", 17), 84L, item(84, "Earlier menu work", 9)));

        var read = composition.read(job, admitted);
        var json = new JsonMapper().valueToTree(FeedbackCompositionService.page(read));
        assertThat(json.at("/practices/0/occurrences/0/item/id").asString()).isEqualTo("42");
        assertThat(json.at("/practices/0/occurrences/1/item/id").asString()).isEqualTo("84");
        assertThat(json.at("/practices/0/occurrences/1/item/title").asString()).isEqualTo("Earlier menu work");
        assertThat(json.at("/practices/0/occurrences/1/item/label").asString()).isEqualTo("#9");
        assertThat(json.at("/practices/0/occurrences/1/item/url").asString())
                .isEqualTo("https://example.test/project/pull/9");
    }

    @Test
    void shouldRefuseALineNoteThatCleaningWouldEmptyAndCheckItOnceItKeepsWords() {
        var read = composition.read(job, admitted);
        UUID first = UUID.randomUUID(), second = UUID.randomUUID();
        var rows = List.of(new AdmittedResultSnapshot(
                current.resultId(),
                admitted.getFirst().candidate(),
                Stream.of(first, second)
                        .map(id -> new AdmittedProblemSnapshot(id, mock(ProblemCandidate.class)))
                        .toList()));
        var anchors = Map.of(
                new ComposedFeedback.Anchor(first, 0), new FeedbackAnchor("Menu.swift", 4, 4, CitationSide.NEW),
                new ComposedFeedback.Anchor(second, 0), new FeedbackAnchor("Menu.swift", 9, 9, CitationSide.NEW));
        Function<String, FeedbackPackage> request = words -> new FeedbackPackage(
                List.of(current.resultId()),
                List.of(new ComposedFeedback(
                        FeedbackDestination.ON_WORK,
                        List.of(current.resultId()),
                        null,
                        List.of(
                                new ComposedFeedback.Note(first, 0, "Move the decoding out of the view."),
                                new ComposedFeedback.Note(second, 0, words)),
                        null,
                        new FeedbackCompositionTrace(
                                List.of(note(0, first), note(1, second)), List.of(), null, current.resultId()),
                        null)),
                true,
                null,
                null,
                null);

        var admitted = new AdmittedResultProjectionService.Admitted(rows, Set.of(), anchors);
        assertThatThrownBy(() -> composition.check(job, request.apply("The severity is MAJOR."), admitted, read, false))
                .isInstanceOfSatisfying(FeedbackTextRefusedException.class, refused -> {
                    assertThat(refused.rule()).isEqualTo("ONLY_REVIEW_TERMS");
                    assertThat(refused.field()).isEqualTo("notes[1]");
                });
        verify(feedback, never()).checkPackage(anyLong(), any(), any(), any());

        var kept = request.apply("The severity is MAJOR. Keep the failure cause.");
        composition.check(job, kept, admitted, read, false);
        verify(feedback).checkPackage(anyLong(), any(), any(), any());
    }

    private FeedbackCompositionTrace.CopySupport note(int position, UUID problemId) {
        return new FeedbackCompositionTrace.CopySupport(
                FeedbackCopyKind.LINE_NOTE,
                position,
                List.of(new FeedbackCompositionTrace.Support(current.resultId(), problemId)));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldKeepMissingDisplayMetadataUnknownWithoutChangingTheSupportDecision(boolean indexed) {
        var unknown = new ItemRefDTO(
                "84", "scm.pull_request", null, null, "Pull or merge request", null, null, null, null, null);
        when(references.modelItems(1, List.of(42L, 84L))).thenReturn(indexed ? Map.of(84L, unknown) : Map.of());

        var read = composition.read(job, admitted);
        var json = new JsonMapper().valueToTree(FeedbackCompositionService.page(read));
        assertThat(json.at("/practices/0/decision").asString()).isEqualTo("ADMIT");
        var item = json.at("/practices/0/occurrences/1/item");
        if (indexed) {
            assertThat(item.path("title").isNull()).isTrue();
            assertThat(item.path("url").isNull()).isTrue();
        } else {
            assertThat(item.isNull()).isTrue();
        }
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "missing",
                "authority",
                "author",
                "outcome",
                "practice",
                "item",
                "kind",
                "summary",
                "explanation",
                "evidence",
                "time"
            })
    void shouldRefuseAllPageSupportWhenTheOlderWorkNoLongerMatches(String change) {
        switch (change) {
            case "missing" ->
                when(history.find(1, earlier.resultId(), 5, SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW))
                        .thenReturn(Optional.empty());
            case "authority" -> doReturn(false).when(earlier).copyAuthorityComplete();
            case "author" -> doReturn(6L).when(earlier).developerAccountId();
            case "outcome" -> doReturn(ResultOutcome.MET).when(earlier).outcome();
            case "practice" -> doReturn("naming").when(earlier).practiceSlug();
            case "item" -> doReturn(85L).when(earlier).itemId();
            case "kind" -> doReturn("scm.issue").when(earlier).itemKind();
            case "summary" -> doReturn("Changed summary").when(earlier).summary();
            case "explanation" -> doReturn("Changed explanation").when(earlier).explanation();
            case "evidence" ->
                doReturn(new JsonMapper().createObjectNode()).when(earlier).evidence();
            case "time" -> doReturn(AT.plusSeconds(1)).when(earlier).recordedAt();
            default -> throw new AssertionError(change);
        }

        var read = composition.read(job, admitted);
        assertThat(Objects.requireNonNull(read.context().practicePageSupport()).state())
                .isEqualTo(PracticePageSupport.State.REFUSED);
        assertThat(read.support()).isEmpty();
        assertThat(read.supportItems()).isEmpty();
        assertThat(read.context().conversationEligibility()).isEqualTo(conversation);
        verifyNoInteractions(references);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldReadNoPrivateFeedbackWithoutOneIdentifiedDeveloper(boolean mixed) {
        var candidate = spy(admitted.getFirst().candidate());
        doReturn(mixed ? 6L : null).when(candidate).developerId();
        var other = new AdmittedResultSnapshot(UUID.randomUUID(), candidate, List.of());
        var rows = mixed ? List.of(admitted.getFirst(), other) : List.of(other);

        assertThat(composition.privateProgress(job, rows)).isEqualTo(PrivateFeedbackProgress.NONE);
        assertThat(composition.read(job, rows).context()).isEqualTo(new FeedbackCompositionContext(null, null));
        verifyNoInteractions(feedback, history, references);
    }

    @Test
    void shouldNotRepeatTheDisplayReadWhenPreparationRechecksSupport() {
        var read = composition.readForPreparation(job, admitted, null);
        assertThat(read.support())
                .extracting(ResultHistoryEntry::resultId)
                .containsExactly(current.resultId(), earlier.resultId());
        assertThat(read.supportItems()).isEmpty();
        verifyNoInteractions(references);
    }

    /**
     * ADR 0160 item 6: the newest pieces for the mentor's practice-page call are selected over both destinations, as for a
     * composition of both, so a card that newer notes push out of that window is not read either. Only the copies of the
     * cards count as read: the call leaves the notes out.
     */
    @Test
    void shouldReadThePracticePagesCardsFromTheSharedWindow() {
        var card = entry(FeedbackDestination.PRACTICE_PAGE);
        var note = entry(FeedbackDestination.CONVERSATION);
        when(copies.of(any())).thenReturn(new HistoryCopy(true, List.of(), List.of(), List.of()));
        when(feedbackHistory.forPrivateComposition(eq(1L), eq(job.getReviewId()), eq(5L), any(), eq(30)))
                .thenReturn(Optional.of(new PrivateFeedbackHistory(AT, 30, true, 0, List.of(note, card))));

        var read = composition.readForPracticePage(job.getWorkspaceId(), job.getReviewId(), admitted, Set.of(), AT);

        assertThat(Objects.requireNonNull(read.privateHistory()).entries()).containsExactly(note, card);
        verify(copies).of(any());
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Collection<PrivateFeedbackHistory.Route>> routes = ArgumentCaptor.forClass(Collection.class);
        verify(feedbackHistory).forPrivateComposition(eq(1L), eq(job.getReviewId()), eq(5L), routes.capture(), eq(30));
        assertThat(routes.getValue())
                .containsExactly(
                        new PrivateFeedbackHistory.Route(11, FeedbackDestination.PRACTICE_PAGE),
                        new PrivateFeedbackHistory.Route(11, FeedbackDestination.CONVERSATION));
    }

    private static PrivateFeedbackHistory.Entry entry(FeedbackDestination destination) {
        var row = mock(FeedbackHistoryEntry.class);
        when(row.destination()).thenReturn(destination);
        return new PrivateFeedbackHistory.Entry(row, List.of(), Currentness.CURRENT, false, null);
    }

    private static PracticePageSupport.Occurrence occurrence(ResultHistoryEntry row) {
        return new PracticePageSupport.Occurrence(
                row.resultId(),
                row.itemKind(),
                Long.toString(row.itemId()),
                row.outcome(),
                row.origin(),
                Objects.requireNonNull(row.summary()),
                row.explanation(),
                row.evidence(),
                "21",
                row.recordedAt());
    }

    private ResultHistoryEntry result(long itemId) {
        return new ResultHistoryEntry(
                UUID.randomUUID(),
                job.getReviewId(),
                11,
                "view-io",
                "View I/O",
                1,
                itemId,
                "scm.pull_request",
                "v1",
                5L,
                ResultOutcome.NOT_MET,
                null,
                "View owns I/O",
                AT,
                null,
                null,
                AT,
                ResultHistoryEntry.StoredWorkVersion.SAME,
                List.of(),
                List.of(),
                List.of(),
                new ItemRef(1, itemId, new ItemKind("scm.pull_request"), itemId, null, null),
                ReviewOrigin.EVENT,
                "The view decodes data.",
                null,
                null,
                null,
                null,
                (short) 1,
                List.of(),
                List.of(),
                List.of(),
                true);
    }

    private static ItemRefDTO item(long id, String title, int number) {
        return new ItemRefDTO(
                Long.toString(id),
                "scm.pull_request",
                null,
                IntegrationKind.GITHUB,
                "#" + number,
                title,
                "https://example.test/project/pull/" + number,
                "example/project",
                null,
                null);
    }
}
