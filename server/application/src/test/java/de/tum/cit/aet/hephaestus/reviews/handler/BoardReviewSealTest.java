package de.tum.cit.aet.hephaestus.reviews.handler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.reviews.handler.BoardReviewSeal.BoardHold;
import de.tum.cit.aet.hephaestus.reviews.job.FeedbackProducerReason;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.spi.BoardFeedbackPort;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewProducerPin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedBoardReviewHandoff;
import de.tum.cit.aet.hephaestus.work.spi.Boards;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.workspaces.spi.SharedWorkAiPermission;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

/** The board seal's authority, pin and inbox event. */
@Tag("unit")
class BoardReviewSealTest {
    private static final ItemRef PULL_REQUEST = new ItemRef(1, 2, new ItemKind("scm.pull_request"), 20L, null, null);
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
        when(sharedWorkAi.permitsSharedWork(anyLong())).thenReturn(true);
    }

    @Test
    void shouldHoldNoBoardForAPinnedReviewOrAReviewOfOtherWork() {
        boardReview(ReviewOrigin.REQUEST, true);
        when(pins.hasPin(job.getWorkspaceId(), job.getReviewId())).thenReturn(true);
        assertThat(hold()).as("T4: a pinned review").isEqualTo(BoardHold.NONE);

        when(pins.hasPin(anyLong(), any())).thenReturn(false);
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

        assertThat(chooseBoard(new BoardHold.Locked(BOARD))).as("T3").isTrue();
        verify(handoff)
                .admitBoard(argThat(admission -> admission.boardId() == BOARD
                        && admission.reviewId().equals(job.getReviewId())
                        && admission.jobId().equals(job.getId())
                        && admission.admissionDigest().equals("d")));
        verify(pins).pinBoard(job.getWorkspaceId(), job.getReviewId());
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
        when(pins.hasPin(job.getWorkspaceId(), job.getReviewId())).thenReturn(true);

        assertThat(chooseBoard(new BoardHold.Locked(BOARD))).as("T4").isFalse();
        verify(pins, never()).pinBoard(anyLong(), any());
        verify(handoff, never()).admitBoard(any());
        verify(boardFeedback, never()).withheld(anyLong(), any(), any());
    }

    @Test
    void shouldNotBindTheBoardWhenTheReviewHasAnotherEvent() {
        when(handoff.admitBoard(any())).thenReturn(new SealedBoardReviewHandoff.BoardAdmission.Mismatched());

        assertWithheld(new BoardHold.Locked(BOARD), FeedbackProducerReason.EVENT_MISMATCH);
    }

    @Test
    void shouldFailTheSealWhenTheBoardRecordIsRefused() {
        doThrow(new IllegalStateException("refused")).when(boardFeedback).withheld(anyLong(), any(), any());

        assertThatThrownBy(() -> chooseBoard(new BoardHold.Refused(FeedbackProducerReason.NOT_REQUESTED)))
                .as("T16: a refusal is a defect, and the seal's transaction rolls back")
                .isInstanceOf(IllegalStateException.class);
        verify(pins, never()).pinBoard(anyLong(), any());
        verify(boardFeedback).withheld(anyLong(), any(), any());
    }

    private void assertWithheld(BoardHold hold, FeedbackProducerReason reason) {
        assertThat(chooseBoard(hold)).as(reason.name()).isFalse();
        verify(boardFeedback).withheld(job.getWorkspaceId(), job.getReviewId(), reason);
        clearInvocations(boardFeedback);
    }

    private boolean chooseBoard(BoardHold hold) {
        return selection().accept(job, "d", hold);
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

    private BoardReviewSeal selection() {
        return new BoardReviewSeal(
                pins,
                mock(OwnerScope.class),
                events,
                reviews,
                workspaces,
                boards,
                handoff,
                boardFeedback,
                sharedWorkAi);
    }
}
