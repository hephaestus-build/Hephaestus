package de.tum.cit.aet.hephaestus.reviews.handler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.reviews.handler.FeedbackProducerSelection.BoardHold;
import de.tum.cit.aet.hephaestus.reviews.job.FeedbackProducerReason;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.spi.BoardFeedbackPort;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackProducer;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewProducerPin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedBoardReviewHandoff;
import de.tum.cit.aet.hephaestus.work.spi.Boards;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.workspaces.spi.SharedWorkAiPermission;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;

/** The selector's decision table (RV1-DESIGN.md S1, S2, S7, S8, S8c, S9 to S12) with the pin and the intake mocked. */
@Tag("unit")
class FeedbackProducerSelectionTest {
    private static final ItemRef PULL_REQUEST = new ItemRef(1, 2, new ItemKind("scm.pull_request"), 20L, null, null);
    private static final ItemRef ISSUE = new ItemRef(1, 2, new ItemKind("scm.issue"), 20L, null, null);
    private static final ItemRef PULL_REQUEST_REVIEW =
            new ItemRef(1, 2, new ItemKind("scm.pull_request_review"), 20L, null, null);
    private static final ItemRef DOCUMENT = new ItemRef(1, 2, new ItemKind("docs.document"), 20L, null, null);
    private static final ItemRef BOARD_ITEM = new ItemRef(1, 3, new ItemKind("design.board"), 30L, null, null);
    private static final long BOARD = 30L;

    private final ReviewProducerPin pins = mock(ReviewProducerPin.class);
    private final ReviewSnapshotQuery reviews = mock(ReviewSnapshotQuery.class);
    private final WorkspaceLocks workspaces = mock(WorkspaceLocks.class);
    private final Boards boards = mock(Boards.class);
    private final SealedBoardReviewHandoff handoff = mock(SealedBoardReviewHandoff.class);
    private final BoardFeedbackPort boardFeedback = mock(BoardFeedbackPort.class);
    private final SharedWorkAiPermission sharedWorkAi = mock(SharedWorkAiPermission.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final ReviewJob job = RuntimeReviewTestData.job();

    @BeforeEach
    void open() {
        when(pins.pinned(anyLong(), any())).thenReturn(Optional.empty());
        when(sharedWorkAi.permitsSharedWork(anyLong())).thenReturn(true);
    }

    @Test
    void shouldSealOnlyTheObservationsOfWorkThatTakesNoFeedback() {
        var selection = selection();
        for (var kind : List.of("scm.file", "scm.repository", "docs.document", "chat.thread")) {
            var item = new ItemRef(1, 2, new ItemKind(kind), 20L, null, null);
            assertThat(selection.choose(job, review(item, ReviewOrigin.REQUEST), "d", BoardHold.NONE))
                    .as(kind)
                    .isEqualTo(choice(FeedbackProducer.OBSERVATIONS, FeedbackProducerReason.NO_FEEDBACK_ROUTE));
        }
        for (var item : List.of(PULL_REQUEST, ISSUE, DOCUMENT))
            assertThat(selection.choose(job, review(item, ReviewOrigin.BACKFILL), "d", BoardHold.NONE))
                    .as("a backfill of %s", item.kind())
                    .isEqualTo(choice(FeedbackProducer.OBSERVATIONS, FeedbackProducerReason.BACKFILL));

        verify(pins, times(7)).pin(job.getWorkspaceId(), job.getReviewId(), FeedbackProducer.OBSERVATIONS);
        verify(boardFeedback, never()).withheld(anyLong(), any(), any());
    }

    @Test
    void shouldKeepTheReviewWriterForEachKindOfPersonalWork() {
        for (var item : List.of(PULL_REQUEST, ISSUE, PULL_REQUEST_REVIEW))
            assertThat(choose(review(item, ReviewOrigin.REQUEST)))
                    .isEqualTo(choice(FeedbackProducer.LEGACY, FeedbackProducerReason.GATE_CLOSED));
        verify(pins, times(3)).pin(job.getWorkspaceId(), job.getReviewId(), FeedbackProducer.LEGACY);
        verify(handoff, never()).admitBoard(any());
    }

    @Test
    void shouldAnnounceEachSealOnceWithItsProducerAndReasonAndTheIdsOfItsReviewOnly() {

        choose(review(PULL_REQUEST, ReviewOrigin.REQUEST));

        assertThat(announced())
                .singleElement()
                .isEqualTo(new ReviewProducerChosen(
                        job.getId(),
                        job.getReviewId(),
                        job.getWorkspaceId(),
                        FeedbackProducer.LEGACY,
                        FeedbackProducerReason.GATE_CLOSED));
    }

    @Test
    void shouldAnnounceALaterSealOfAPinnedReviewAndAnEndedVersionByTheProducerThatTheyTake() {
        when(pins.pinned(job.getWorkspaceId(), job.getReviewId())).thenReturn(Optional.of(FeedbackProducer.MENTOR));

        choose(review(PULL_REQUEST, ReviewOrigin.REQUEST));
        selection().observationsOnly(job, BoardHold.NONE);

        assertThat(announced())
                .extracting(ReviewProducerChosen::producer, ReviewProducerChosen::reason)
                .containsExactly(
                        tuple(FeedbackProducer.MENTOR, FeedbackProducerReason.INHERITED),
                        tuple(FeedbackProducer.MENTOR, FeedbackProducerReason.INHERITED));

        when(pins.pinned(job.getWorkspaceId(), job.getReviewId())).thenReturn(Optional.empty());
        selection().observationsOnly(job, BoardHold.NONE);

        assertThat(announced())
                .last()
                .extracting(ReviewProducerChosen::producer, ReviewProducerChosen::reason)
                .containsExactly(FeedbackProducer.OBSERVATIONS, FeedbackProducerReason.BOARD_REVIEWS_OFF);
    }

    @Test
    void shouldHoldNoBoardForAPinnedReviewOrAReviewOfOtherWork() {
        boardReview(ReviewOrigin.REQUEST, true);
        when(pins.pinned(job.getWorkspaceId(), job.getReviewId())).thenReturn(Optional.of(FeedbackProducer.BOARD));
        assertThat(hold()).as("T4: a pinned review").isEqualTo(BoardHold.NONE);

        when(pins.pinned(anyLong(), any())).thenReturn(Optional.empty());
        facts(PULL_REQUEST, ReviewOrigin.REQUEST);
        assertThat(hold()).as("T13: a person's pull request").isEqualTo(BoardHold.NONE);
        verifyNoInteractions(boards);
        // The seal loads the review entity only under its lock.
        verify(reviews, never()).find(anyLong(), any());
    }

    @Test
    void shouldRefuseABoardReviewBeforeAnyLockInTheOrderOfTheRule() {
        boardReview(ReviewOrigin.REQUEST, false);
        assertThat(hold())
                .as("T2: an inactive workspace")
                .isEqualTo(new BoardHold.Refused(FeedbackProducerReason.WORKSPACE_INACTIVE));
        boardReview(ReviewOrigin.EVENT, true);
        assertThat(hold())
                .as("T8: nobody requested the review")
                .isEqualTo(new BoardHold.Refused(FeedbackProducerReason.NOT_REQUESTED));
        boardReview(ReviewOrigin.REQUEST, true);
        when(sharedWorkAi.permitsSharedWork(job.getWorkspaceId())).thenReturn(false);
        assertThat(hold())
                .as("T5: the workspace's rule for board reviews is off")
                .isEqualTo(new BoardHold.Refused(FeedbackProducerReason.BOARD_REVIEWS_OFF));
        verifyNoInteractions(boards);
    }

    @Test
    void shouldHoldTheBoardOfARequestedReview() {
        boardReview(ReviewOrigin.REQUEST, true);
        when(boards.hold(job.getWorkspaceId(), BOARD)).thenReturn(true);

        assertThat(hold()).isEqualTo(new BoardHold.Locked(BOARD));
        verify(boards).hold(job.getWorkspaceId(), BOARD);
        verify(sharedWorkAi).permitsSharedWork(job.getWorkspaceId());

        when(boards.hold(job.getWorkspaceId(), BOARD)).thenReturn(false);
        assertThat(hold()).isEqualTo(new BoardHold.Refused(FeedbackProducerReason.NO_CURRENT_BOARD));
    }

    @Test
    void shouldGiveTheMentorARequestedBoardReview() {
        when(handoff.admitBoard(any()))
                .thenReturn(new SealedBoardReviewHandoff.BoardAdmission.Admitted(UUID.randomUUID()));

        assertThat(chooseBoard(new BoardHold.Locked(BOARD)))
                .as("T3")
                .isEqualTo(choice(FeedbackProducer.BOARD, FeedbackProducerReason.BOARD_BOUND));
        verify(handoff)
                .admitBoard(argThat(admission -> admission.boardId() == BOARD
                        && admission.reviewId().equals(job.getReviewId())
                        && admission.jobId().equals(job.getId())
                        && admission.admissionDigest().equals("d")));
        verify(pins).pin(job.getWorkspaceId(), job.getReviewId(), FeedbackProducer.BOARD);
        verify(boardFeedback, never()).withheld(anyLong(), any(), any());
    }

    @Test
    void shouldRecordForTheBoardWhyItGetsOnlyTheObservations() {
        assertWithheld(
                new BoardHold.Refused(FeedbackProducerReason.BOARD_REVIEWS_OFF),
                FeedbackProducerReason.BOARD_REVIEWS_OFF); // T5
        assertWithheld(
                new BoardHold.Refused(FeedbackProducerReason.NO_CURRENT_BOARD),
                FeedbackProducerReason.NO_CURRENT_BOARD); // T7
        assertWithheld(
                new BoardHold.Refused(FeedbackProducerReason.NOT_REQUESTED),
                FeedbackProducerReason.NOT_REQUESTED); // T8
        verify(handoff, never()).admitBoard(any());
    }

    @Test
    void shouldRecordNothingAndCallNothingForABoardReviewThatIsPinned() {
        when(pins.pinned(job.getWorkspaceId(), job.getReviewId())).thenReturn(Optional.of(FeedbackProducer.BOARD));

        assertThat(chooseBoard(new BoardHold.Locked(BOARD)))
                .as("T4")
                .isEqualTo(choice(FeedbackProducer.BOARD, FeedbackProducerReason.INHERITED));
        verify(pins, never()).pin(anyLong(), any(), any());
        verify(handoff, never()).admitBoard(any());
        verify(boardFeedback, never()).withheld(anyLong(), any(), any());
    }

    @Test
    void shouldNotBindTheBoardWhenTheReviewHasAnotherEvent() {
        when(handoff.admitBoard(any())).thenReturn(new SealedBoardReviewHandoff.BoardAdmission.Mismatched());

        assertWithheld(new BoardHold.Locked(BOARD), FeedbackProducerReason.EVENT_MISMATCH);
    }

    @Test
    void shouldRecordNothingForTheBoardWhenTheSubmittedVersionEnded() {
        assertThat(selection().observationsOnly(job, new BoardHold.Locked(BOARD)))
                .as("T15")
                .isEqualTo(choice(FeedbackProducer.OBSERVATIONS, FeedbackProducerReason.NO_CURRENT_BOARD));
        assertThat(selection().observationsOnly(job, new BoardHold.Refused(FeedbackProducerReason.NOT_REQUESTED)))
                .isEqualTo(choice(FeedbackProducer.OBSERVATIONS, FeedbackProducerReason.NOT_REQUESTED));
        verify(boardFeedback, never()).withheld(anyLong(), any(), any());
    }

    @Test
    void shouldFailTheSealWhenTheBoardRecordIsRefused() {
        doThrow(new IllegalStateException("refused")).when(boardFeedback).withheld(anyLong(), any(), any());

        assertThatThrownBy(() -> chooseBoard(new BoardHold.Refused(FeedbackProducerReason.NOT_REQUESTED)))
                .as("T16: a refusal is a defect, and the seal's transaction rolls back")
                .isInstanceOf(IllegalStateException.class);
        // The record's rule reads the pin, so the pin comes first.
        var order = inOrder(pins, boardFeedback);
        order.verify(pins).pin(job.getWorkspaceId(), job.getReviewId(), FeedbackProducer.OBSERVATIONS);
        order.verify(boardFeedback).withheld(anyLong(), any(), any());
    }

    private void assertWithheld(BoardHold hold, FeedbackProducerReason reason) {
        assertThat(chooseBoard(hold)).as(reason.name()).isEqualTo(choice(FeedbackProducer.OBSERVATIONS, reason));
        verify(boardFeedback).withheld(job.getWorkspaceId(), job.getReviewId(), reason);
        clearInvocations(boardFeedback);
    }

    private FeedbackProducerSelection.Choice chooseBoard(BoardHold hold) {
        return selection().choose(job, review(BOARD_ITEM, ReviewOrigin.REQUEST), "d", hold);
    }

    private BoardHold hold() {
        return selection().holdBoard(job.getWorkspaceId(), job.getReviewId());
    }

    private void facts(ItemRef item, ReviewOrigin origin) {
        when(reviews.audienceFacts(job.getWorkspaceId(), job.getReviewId()))
                .thenReturn(Optional.of(new ReviewSnapshotQuery.AudienceFacts(ReviewKind.ITEM, origin, item)));
    }

    private void boardReview(ReviewOrigin origin, boolean activeWorkspace) {
        facts(BOARD_ITEM, origin);
        when(workspaces.holdActive(job.getWorkspaceId())).thenReturn(activeWorkspace);
    }

    private List<ReviewProducerChosen> announced() {
        var captor = ArgumentCaptor.forClass(Object.class);
        verify(events, atLeast(0)).publishEvent(captor.capture());
        return captor.getAllValues().stream()
                .filter(ReviewProducerChosen.class::isInstance)
                .map(ReviewProducerChosen.class::cast)
                .toList();
    }

    private FeedbackProducerSelection.Choice choose(ReviewSnapshot review) {
        return selection().choose(job, review, "d", BoardHold.NONE);
    }

    private FeedbackProducerSelection selection() {
        return new FeedbackProducerSelection(
                pins, events, reviews, workspaces, boards, handoff, boardFeedback, sharedWorkAi);
    }

    private static FeedbackProducerSelection.Choice choice(FeedbackProducer producer, FeedbackProducerReason reason) {
        return new FeedbackProducerSelection.Choice(producer, reason);
    }

    private static ReviewSnapshot review(ItemRef item, ReviewOrigin origin) {
        return new ReviewSnapshot(RuntimeReviewTestData.REVIEW, 1, item, ReviewKind.ITEM, null, origin, 1, List.of());
    }
}
