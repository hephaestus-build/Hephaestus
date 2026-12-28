package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.mentor.board.BoardFeedbackStore;
import de.tum.cit.aet.hephaestus.mentor.board.BoardPost;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackModeQuery;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackPlaces;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.BoardFeedbackPort;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedReviewReads;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedReviewReads.PreviousBoardReview;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedReviewReads.SealedBoardResult;
import de.tum.cit.aet.hephaestus.reviews.spi.StoppedPractices;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The checks and writes of board feedback's commit (RV3 V24, V40, § 4 the board commit; #5617 note 3). */
@Tag("unit")
class BoardFeedbackCommitTest {
    private static final long WORKSPACE = 41;
    private static final long PRACTICE = 3;
    private static final Instant SEALED = Instant.parse("2026-12-03T09:00:00Z");

    private final SealedReviewReads reads = mock(SealedReviewReads.class);
    private final BoardFeedbackPort feedback = mock(BoardFeedbackPort.class);
    private final BoardFeedbackStore store = mock(BoardFeedbackStore.class);
    private final FeedbackModeQuery feedbackModes = mock(FeedbackModeQuery.class);
    private final StoppedPractices stoppedPractices = mock(StoppedPractices.class);
    private final BoardFeedbackCommit commit =
            new BoardFeedbackCommit(reads, feedbackModes, stoppedPractices, feedback, store);

    private final long board = 70;
    private final UUID review = UUID.randomUUID();
    private final UUID previous = UUID.randomUUID();
    private final UUID current = UUID.randomUUID();
    private final UUID earlier = UUID.randomUUID();
    private final UUID requestId = UUID.randomUUID();
    private final MentorRequest request = mock(MentorRequest.class);
    private final MentorAttempt attempt = mock(MentorAttempt.class);

    BoardFeedbackCommitTest() {
        when(feedbackModes.effectivePlaces(anyLong(), any())).thenAnswer(call -> {
            Collection<Long> practices = call.getArgument(1);
            return practices.stream()
                    .collect(Collectors.toMap(
                            practice -> practice, practice -> FeedbackPlaces.of(FeedbackMode.AUTOMATIC)));
        });
        when(request.getId()).thenReturn(requestId);
        when(request.getReviewId()).thenReturn(review);
    }

    @Test
    void shouldRecordTheFeedbackThenThePostLast() {
        var reviewed = reviewed(requestId);

        commit.committed(request, attempt, reviewed);

        var order = inOrder(feedback, store);
        order.verify(feedback).delivered(WORKSPACE, review);
        order.verify(store).write(reviewed.post());
    }

    @Test
    void shouldRefuseAPostOfAnotherRequestBeforeItWritesAnything() {
        var reviewed = reviewed(UUID.randomUUID());

        assertThatThrownBy(() -> commit.committed(request, attempt, reviewed))
                .isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(feedback, store);
    }

    @Test
    void shouldHoldWhileEveryResultIsReadAsTheCallReadIt() {
        var currentRows = List.of(row(current));
        when(reads.forBoard(WORKSPACE, board, review)).thenReturn(currentRows);
        var earlierRead = new PreviousBoardReview(previous, SEALED.minusSeconds(60), List.of(row(earlier)));
        when(reads.previousForBoard(WORKSPACE, board, review)).thenReturn(Optional.of(earlierRead));

        assertThat(commit.basisCurrent(attempt, reviewed(requestId))).isTrue();
    }

    /** V40: an erasure froze a result, or a version ended, so the review reads nothing. */
    @Test
    void shouldNotHoldWhenTheReviewNoLongerReads() {
        when(reads.forBoard(WORKSPACE, board, review)).thenReturn(List.of());

        assertThat(commit.basisCurrent(attempt, reviewed(requestId))).isFalse();
    }

    /** #5617 note 3: a result that is missing from the reread counts like a frozen one. */
    @Test
    void shouldNotHoldWhenAResultIsMissingFromTheReread() {
        var replaced = List.of(row(UUID.randomUUID()));
        when(reads.forBoard(WORKSPACE, board, review)).thenReturn(replaced);
        var earlierRead = new PreviousBoardReview(previous, SEALED.minusSeconds(60), List.of(row(earlier)));
        when(reads.previousForBoard(WORKSPACE, board, review)).thenReturn(Optional.of(earlierRead));

        assertThat(commit.basisCurrent(attempt, reviewed(requestId))).isFalse();
    }

    @Test
    void shouldNotHoldWhenThePreviousReviewIsNoLongerTheOneTheCallRead() {
        var currentRows = List.of(row(current));
        when(reads.forBoard(WORKSPACE, board, review)).thenReturn(currentRows);
        when(reads.previousForBoard(WORKSPACE, board, review)).thenReturn(Optional.empty());

        assertThat(commit.basisCurrent(attempt, reviewed(requestId))).isFalse();
    }

    /**
     * Sonnet 3: a practice that the post cites, turned to ON_REQUEST or OFF during the call, ends the attempt with a
     * changed basis, so the post never shows what a message of Hephaestus may not.
     */
    @Test
    void shouldNotHoldWhenACitedPracticeNoLongerShowsItsFeedbackUnasked() {
        var currentRows = List.of(row(current));
        when(reads.forBoard(WORKSPACE, board, review)).thenReturn(currentRows);
        var earlierRead = new PreviousBoardReview(previous, SEALED.minusSeconds(60), List.of(row(earlier)));
        when(reads.previousForBoard(WORKSPACE, board, review)).thenReturn(Optional.of(earlierRead));
        assertThat(commit.basisCurrent(attempt, reviewed(requestId)))
                .as("still shown")
                .isTrue();

        when(stoppedPractices.ofReview(WORKSPACE, review)).thenReturn(Set.of(PRACTICE));
        assertThat(commit.basisCurrent(attempt, reviewed(requestId)))
                .as("stopped and resumed since the review was asked for")
                .isFalse();
        when(stoppedPractices.ofReview(WORKSPACE, review)).thenReturn(Set.of());

        doReturn(Map.of(PRACTICE, FeedbackPlaces.of(FeedbackMode.ON_REQUEST)))
                .when(feedbackModes)
                .effectivePlaces(anyLong(), any());
        assertThat(commit.basisCurrent(attempt, reviewed(requestId)))
                .as("on request")
                .isFalse();

        doReturn(Map.of(PRACTICE, FeedbackPlaces.of(FeedbackMode.OFF)))
                .when(feedbackModes)
                .effectivePlaces(anyLong(), any());
        assertThat(commit.basisCurrent(attempt, reviewed(requestId))).as("off").isFalse();

        doReturn(Map.of(PRACTICE, FeedbackPlaces.stopped(FeedbackMode.AUTOMATIC)))
                .when(feedbackModes)
                .effectivePlaces(anyLong(), any());
        assertThat(commit.basisCurrent(attempt, reviewed(requestId)))
                .as("stopped")
                .isFalse();
    }

    private Outcome.BoardReviewed reviewed(UUID requestId) {
        var post = new BoardPost(
                WORKSPACE,
                board,
                review,
                requestId,
                "The route has no fallback.",
                Set.of(review, previous),
                List.of(
                        new BoardPost.Source(BoardPost.Kind.RESULT, current, true),
                        new BoardPost.Source(BoardPost.Kind.RESULT, earlier, false)));
        return new Outcome.BoardReviewed(new ReviewDecision(ReviewOutcome.NOT_RUN, ReviewOutcome.NOTHING_TO_SAY), post);
    }

    private static SealedBoardResult row(UUID result) {
        var snapshot = mock(AdmittedResultSnapshot.class);
        when(snapshot.id()).thenReturn(result);
        var candidate = mock(ResultCandidate.class);
        when(candidate.practiceId()).thenReturn(PRACTICE);
        when(snapshot.candidate()).thenReturn(candidate);
        return new SealedBoardResult(snapshot, null, UUID.randomUUID(), SEALED, Map.of());
    }
}
