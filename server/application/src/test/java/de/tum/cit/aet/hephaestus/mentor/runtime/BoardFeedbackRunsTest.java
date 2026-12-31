package de.tum.cit.aet.hephaestus.mentor.runtime;

import static de.tum.cit.aet.hephaestus.mentor.review.board.BoardPacketFixtures.result;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.agentruns.spi.ConversationContextShare;
import de.tum.cit.aet.hephaestus.aimodels.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.aimodels.runtime.RuntimePayments;
import de.tum.cit.aet.hephaestus.aimodels.runtime.TextCallbacks;
import de.tum.cit.aet.hephaestus.aimodels.runtime.WorkspaceTextErasures;
import de.tum.cit.aet.hephaestus.mentor.board.BoardFeedbackStore;
import de.tum.cit.aet.hephaestus.mentor.board.BoardPost;
import de.tum.cit.aet.hephaestus.mentor.feedback.BoardFeedbackDue;
import de.tum.cit.aet.hephaestus.mentor.feedback.OpenBoardFeedback;
import de.tum.cit.aet.hephaestus.mentor.review.board.BoardFeedbackRead;
import de.tum.cit.aet.hephaestus.mentor.review.board.BoardSilence;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackModeQuery;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackPlaces;
import de.tum.cit.aet.hephaestus.reviews.spi.BoardFeedbackPort;
import de.tum.cit.aet.hephaestus.reviews.spi.BoardReviewRequesters;
import de.tum.cit.aet.hephaestus.reviews.spi.BoardTextRun;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.Results;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewProducerPin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedReviewReads;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedReviewReads.SealedBoardResult;
import de.tum.cit.aet.hephaestus.reviews.spi.StoppedPractices;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.workspaces.contract.DataHandlingTier;
import de.tum.cit.aet.hephaestus.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

@Tag("unit")
class BoardFeedbackRunsTest {
    private static final long WS = 41;
    private static final long BOARD = 70;
    private static final long PRACTICE = 3;
    private static final Instant NOW = Instant.parse("2026-12-01T09:00:00Z");

    private final UUID review = UUID.randomUUID();
    private final SealedBoardResult row =
            result(PRACTICE, ResultOutcome.NOT_MET, "The route has no fallback", UUID.randomUUID(), NOW);

    private final ObjectMapper json = new ObjectMapper();
    private final Members members = mock(Members.class);
    private final Workspaces workspaces = mock(Workspaces.class);
    private final ConversationContextShare context = mock(ConversationContextShare.class);
    private final ReviewProducerPin reviews = mock(ReviewProducerPin.class);
    private final BoardReviewRequesters requesters = mock(BoardReviewRequesters.class);
    private final ReviewSnapshotQuery snapshots = mock(ReviewSnapshotQuery.class);
    private final OpenBoardFeedback open = mock(OpenBoardFeedback.class);
    private final BoardFeedbackPort records = mock(BoardFeedbackPort.class);
    private final BoardFeedbackStore store = mock(BoardFeedbackStore.class);
    private final SealedReviewReads sealed = mock(SealedReviewReads.class);
    private final FeedbackModeQuery modes = mock(FeedbackModeQuery.class);
    private final StoppedPractices stopped = mock(StoppedPractices.class);
    private final Results results = mock(Results.class);
    private final RunModelRoutes routes = mock(RunModelRoutes.class);
    private final RuntimePayments payments = mock(RuntimePayments.class);
    private final RuntimeClient runtime = mock(RuntimeClient.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final TransactionTemplate transactions = mock(TransactionTemplate.class);

    private final BoardFeedbackRuns runs = new BoardFeedbackRuns(
            mock(OwnerScope.class),
            context,
            members,
            workspaces,
            reviews,
            requesters,
            snapshots,
            open,
            records,
            store,
            new BoardFeedbackRead(sealed, modes, stopped, json),
            results,
            routes,
            payments,
            runtime,
            events,
            transactions,
            json,
            Clock.fixed(NOW, ZoneOffset.UTC));

    @BeforeEach
    void aBoardReviewWaitsForItsFeedback() {
        var status = mock(TransactionStatus.class);
        when(transactions.execute(any()))
                .thenAnswer(call -> call.<TransactionCallback<?>>getArgument(0).doInTransaction(status));
        doAnswer(call -> {
                    call.<Consumer<TransactionStatus>>getArgument(0).accept(status);
                    return null;
                })
                .when(transactions)
                .executeWithoutResult(any());
        when(context.tryShare(WS)).thenReturn(true);
        when(requesters.requesterOf(WS, review)).thenReturn(Optional.of(new BoardReviewRequesters.Requester(9L, true)));
        when(members.mayServeHeld(any())).thenReturn(new ServingAnswer.Go(Set.of(DataHandlingTier.values())));
        when(reviews.holdBoardReview(WS, review)).thenReturn(Optional.of(new ReviewProducerPin.BoardReview(9L)));
        when(open.among(WS, Set.of(review))).thenReturn(Set.of(review));
        when(snapshots.audienceFacts(WS, review))
                .thenReturn(Optional.of(new ReviewSnapshotQuery.AudienceFacts(
                        ReviewKind.ITEM,
                        ReviewOrigin.REQUEST,
                        new ItemRef(WS, 13, new ItemKind(ItemKind.CAPTURED_BOARD), BOARD, null))));
        when(sealed.forBoard(WS, BOARD, review)).thenReturn(List.of(row));
        when(sealed.previousForBoard(WS, BOARD, review)).thenReturn(Optional.empty());
        when(modes.effectivePlaces(eq(WS), any()))
                .thenReturn(Map.of(PRACTICE, FeedbackPlaces.of(FeedbackMode.AUTOMATIC)));
        when(stopped.ofReview(WS, review)).thenReturn(Set.of());
        when(runtime.startText(anyLong(), anyString(), anyString(), anyString(), any()))
                .thenReturn(json.createObjectNode().put("ok", true));
    }

    /** Starts the run, and gives the digest that the runtime tells of what it was asked. */
    private String start(int attempt) {
        runs.start(new BoardFeedbackDue(WS, review, attempt));
        var system = ArgumentCaptor.forClass(String.class);
        var prompt = ArgumentCaptor.forClass(String.class);
        verify(runtime).startText(eq(WS), eq(id(attempt)), system.capture(), prompt.capture(), any());
        return CanonicalDigest.sha256Hex(system.getValue() + "\n" + prompt.getValue());
    }

    private String id(int attempt) {
        return new BoardTextRun(review, attempt).id();
    }

    private String answer() {
        return "{\"body\": \"Add a route\", \"citations\": [\"" + row.result().id() + "\"]}";
    }

    @Test
    void shouldStoreTheAnswerWithItsRecordAndEraseTheRun() {
        var asked = start(1);
        runs.of(WS).ended(id(1), asked, answer(), null);

        verify(records).delivered(WS, review);
        var post = ArgumentCaptor.forClass(BoardPost.class);
        verify(store).write(post.capture());
        assertThat(post.getValue().body()).isEqualTo("Add a route");
        assertThat(post.getValue().boardId()).isEqualTo(BOARD);
        assertThat(post.getValue().results()).containsExactly(row.result().id());
        verify(events).publishEvent(new WorkspaceTextErasures.Erase(WS, id(1)));
    }

    /** The text can hold words of a result that is gone, so it is not stored. */
    @Test
    void shouldAskAgainOnceWhenTheBoardReadsDifferentlyThanTheModelReadIt() {
        var asked = start(1);
        var other = result(PRACTICE, ResultOutcome.NOT_MET, "Another result", row.versionId(), NOW);
        when(sealed.forBoard(WS, BOARD, review)).thenReturn(List.of(row, other));

        runs.of(WS).ended(id(1), asked, answer(), null);
        verify(events).publishEvent(new BoardFeedbackDue(WS, review, 2));
        verifyNoInteractions(records);

        runs.of(WS).ended(id(2), asked, answer(), null);
        verify(records).withheld(WS, review, BoardSilence.SOURCES_CHANGED);
        verifyNoInteractions(store);
    }

    /** A mark that commits after the read of the board is seen by the hold. */
    @Test
    void shouldNotStoreAnAnswerThatRestsOnAResultMarkedIncorrect() {
        var asked = start(1);
        when(results.holdForBoard(
                        WS, Set.of(row.versionId()), Set.of(row.result().id()), Set.of()))
                .thenReturn(Map.of(row.result().id(), new Results.Held.MarkedIncorrect()));
        runs.of(WS).ended(id(1), asked, answer(), null);
        verify(events).publishEvent(new BoardFeedbackDue(WS, review, 2));
        verifyNoInteractions(records, store);
    }

    @Test
    void shouldAskAgainOnceWhenTheAnswerCannotBeUsed() {
        var asked = start(1);
        runs.of(WS).ended(id(1), asked, "Sorry", null);
        verify(events).publishEvent(new BoardFeedbackDue(WS, review, 2));
        runs.of(WS).ended(id(2), asked, "Sorry", null);
        verify(records).withheld(WS, review, BoardSilence.ANSWER_INVALID);
        verifyNoInteractions(store);
    }

    @ParameterizedTest
    @CsvSource({
        "BUDGET_REACHED, BUDGET_REACHED, false",
        "MODEL_UNBOUND, MODEL_UNAVAILABLE, false",
        "ANSWER_TOO_LONG, OUTPUT_LIMIT, true",
        "INVALID_ANSWER, ANSWER_INVALID, true",
        "TIME_LIMIT, TIMED_OUT, true",
        "UNCERTAIN, MODEL_FAILED, true"
    })
    void shouldEndTheRecordOfARunThatFailed(String reason, BoardSilence silence, boolean again) {
        runs.of(WS).ended(id(1), "a".repeat(64), null, reason);
        if (again) {
            verifyNoInteractions(records);
            verify(events).publishEvent(new BoardFeedbackDue(WS, review, 2));
            runs.of(WS).ended(id(2), "a".repeat(64), null, reason);
        }
        verify(records).withheld(WS, review, silence);
    }

    @Test
    void shouldChangeNothingAfterTheRecordEnded() {
        when(open.among(WS, Set.of(review))).thenReturn(Set.of());
        runs.start(new BoardFeedbackDue(WS, review, 1));
        runs.of(WS).ended(id(1), "a".repeat(64), answer(), null);
        verifyNoInteractions(records, store, runtime);
        verify(events).publishEvent(new WorkspaceTextErasures.Erase(WS, id(1)));
        assertThatThrownBy(() -> runs.of(WS)
                        .reserve(new TextCallbacks.Call(id(1), "c".repeat(64), 1, "d".repeat(64)), "text", 100))
                .hasMessage("denied");
        verifyNoInteractions(payments);
    }

    /** The choice of the person who asked decides whether a model may read the board. */
    @Test
    void shouldStopWhenThePersonWhoAskedNoLongerPermitsIt() {
        var asked = start(1);
        when(members.mayServeHeld(any())).thenReturn(new ServingAnswer.Ended(ServingAnswer.EndReason.NO_AI));
        assertThatThrownBy(() ->
                        runs.of(WS).dispatch(new TextCallbacks.Call(id(1), "c".repeat(64), 1, "d".repeat(64)), "lease"))
                .hasMessage("denied");
        runs.of(WS).ended(id(1), asked, answer(), null);
        verify(records).withheld(WS, review, BoardSilence.NOT_ADMITTED);
        verify(payments, never()).dispatch(any(), any(), any());
        verifyNoInteractions(store);
    }

    @ParameterizedTest
    @CsvSource({"ON_REQUEST, false", "AUTOMATIC, true"})
    void shouldNotAskAModelAboutAPracticeThatIsNotShownOnTheWork(FeedbackMode mode, boolean isStopped) {
        when(modes.effectivePlaces(eq(WS), any())).thenReturn(Map.of(PRACTICE, FeedbackPlaces.of(mode)));
        when(stopped.ofReview(WS, review)).thenReturn(isStopped ? Set.of(PRACTICE) : Set.of());
        runs.start(new BoardFeedbackDue(WS, review, 1));
        verify(records).withheld(WS, review, BoardSilence.NOT_ENABLED);
        verifyNoInteractions(runtime);
    }

    @Test
    void shouldEndFeedbackThatNoRunEndedInTime() {
        when(workspaces.allIds()).thenReturn(List.of(WS));
        when(open.dueSince(WS, NOW.minus(Duration.ofHours(1)))).thenReturn(List.of(review));
        runs.endOverdue();
        verify(records).withheld(WS, review, BoardSilence.TIMED_OUT);
        verify(events).publishEvent(new WorkspaceTextErasures.Erase(WS, id(1)));
        verify(events).publishEvent(new WorkspaceTextErasures.Erase(WS, id(2)));
    }
}
