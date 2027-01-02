package de.tum.cit.aet.hephaestus.mentoring.sessions;

import static de.tum.cit.aet.hephaestus.mentoring.conversations.review.board.BoardPacketFixtures.problem;
import static de.tum.cit.aet.hephaestus.mentoring.conversations.review.board.BoardPacketFixtures.strength;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.ai.models.spi.ConversationContextShare;
import de.tum.cit.aet.hephaestus.mentoring.conversations.board.BoardFeedbackStore;
import de.tum.cit.aet.hephaestus.mentoring.conversations.board.BoardPost;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.BoardFeedbackDoor.Answer;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.BoardFeedbackDoor.Waiting;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.BoardFeedbackDoor.Words;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.OpenBoardFeedback;
import de.tum.cit.aet.hephaestus.mentoring.conversations.review.board.BoardFeedbackRead;
import de.tum.cit.aet.hephaestus.mentoring.conversations.review.board.BoardSilence;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.DataHandlingTier;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ServingAnswer;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.BoardFindings;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.BoardFindings.Found;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.StoppedFindings;
import de.tum.cit.aet.hephaestus.reviews.requests.spi.BoardReviewRequesters;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ApprovedBoardReviews;
import de.tum.cit.aet.hephaestus.reviews.review.spi.BoardFeedbackPort;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

@Tag("unit")
class BoardFeedbackDeskTest {
    private static final long WS = 41;
    private static final long ITEM = 13;
    private static final long BOARD = 70;
    private static final Instant NOW = Instant.parse("2026-12-01T09:00:00Z");

    private final UUID review = UUID.randomUUID();
    private final Set<UUID> open = new HashSet<>(Set.of(review));
    private final Found found = problem("The route has no fallback", UUID.randomUUID());

    private final Members members = mock(Members.class);
    private final Workspaces workspaces = mock(Workspaces.class);
    private final ConversationContextShare context = mock(ConversationContextShare.class);
    private final ApprovedBoardReviews reviews = mock(ApprovedBoardReviews.class);
    private final BoardReviewRequesters requesters = mock(BoardReviewRequesters.class);
    private final OpenBoardFeedback waiting = mock(OpenBoardFeedback.class);
    private final BoardFeedbackPort records = mock(BoardFeedbackPort.class);
    private final BoardFeedbackStore store = mock(BoardFeedbackStore.class);
    private final BoardFindings findings = mock(BoardFindings.class);
    private final StoppedFindings stopped = mock(StoppedFindings.class);
    private final TransactionTemplate transactions = mock(TransactionTemplate.class);

    private final BoardFeedbackDesk desk = new BoardFeedbackDesk(
            mock(OwnerScope.class),
            context,
            members,
            reviews,
            requesters,
            waiting,
            records,
            store,
            new BoardFeedbackRead(findings, stopped, new ObjectMapper()),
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
        when(members.mayServeHeld(any())).thenReturn(new ServingAnswer.Go(Set.of(DataHandlingTier.values())));
        when(requesters.ofBoard(WS, ITEM)).thenReturn(List.of(review));
        when(waiting.among(eq(WS), any())).thenAnswer(call -> {
            var asked = new HashSet<>(call.<Collection<UUID>>getArgument(1));
            asked.retainAll(open);
            return asked;
        });
        doAnswer(call -> open.remove(call.<UUID>getArgument(1))).when(records).withheld(eq(WS), any(), any());
        doAnswer(call -> open.remove(call.<UUID>getArgument(1))).when(records).delivered(eq(WS), any());
        when(findings.previous(eq(WS), eq(ITEM), any())).thenReturn(Optional.empty());
        when(findings.hold(eq(WS), any())).thenReturn(true);
        reviewed(review, 9, found);
    }

    private void reviewed(UUID one, long requester, Found said) {
        when(requesters.requesterOf(WS, one))
                .thenReturn(Optional.of(new BoardReviewRequesters.Requester(requester, true)));
        when(reviews.hold(WS, one)).thenReturn(Optional.of(new ApprovedBoardReviews.BoardReview(requester, BOARD)));
        when(findings.ofReview(WS, ITEM, one)).thenReturn(List.of(said));
    }

    private Waiting read() {
        return Objects.requireNonNull(desk.waiting(WS, ITEM));
    }

    private Words words(Waiting read, String body) {
        return new Words(
                UUID.randomUUID(),
                read.review(),
                read.seen(),
                body,
                List.of(found.versionId().toString()));
    }

    @Test
    void shouldStoreTheWordsOnceWithTheRecordOfTheReview() {
        var words = words(read(), "Add a route");
        assertThat(desk.write(WS, ITEM, words)).isEqualTo(Answer.DONE);

        verify(records).delivered(WS, review);
        var post = ArgumentCaptor.forClass(BoardPost.class);
        verify(store).write(post.capture());
        assertThat(post.getValue().body()).isEqualTo("Add a route");
        assertThat(post.getValue().boardId()).isEqualTo(BOARD);
        assertThat(post.getValue().findings()).containsExactly(found.versionId());

        assertThat(desk.write(WS, ITEM, words)).isEqualTo(Answer.NOT_WAITING);
        assertThat(desk.waiting(WS, ITEM)).isNull();
        verifyNoMoreInteractions(store);
    }

    /** The text can hold words of a Finding that is gone, so it is not stored. */
    @Test
    void shouldAskToReadAgainWhenTheBoardReadsDifferently() {
        var words = words(read(), "Add a route");
        var other = problem("Another Finding", found.boardVersion());
        when(findings.ofReview(WS, ITEM, review)).thenReturn(List.of(found, other));

        assertThat(desk.write(WS, ITEM, words)).isEqualTo(Answer.CHANGED);
        verifyNoInteractions(records, store);
        assertThat(desk.write(WS, ITEM, words(read(), "Add a route"))).isEqualTo(Answer.DONE);
    }

    /** A correction that commits after the read of the board is seen by the hold. */
    @Test
    void shouldNotStoreWordsThatRestOnACorrectedFinding() {
        when(findings.hold(WS, Set.of(found.versionId()))).thenReturn(false);
        assertThat(desk.write(WS, ITEM, words(read(), "Add a route"))).isEqualTo(Answer.CHANGED);
        verifyNoInteractions(records, store);
    }

    @Test
    void shouldKeepTheReviewWaitingWhenTheWordsAreRefused() {
        assertThat(desk.write(WS, ITEM, words(read(), "The score is low"))).isEqualTo(Answer.GRADE_WORD);
        verifyNoInteractions(records, store);
        assertThat(read().review()).isEqualTo(review);
    }

    @Test
    void shouldRecordThatTheSessionDecidedToSayNothing() {
        assertThat(desk.leave(WS, ITEM, review)).isEqualTo(Answer.DONE);
        assertThat(desk.leave(WS, ITEM, review)).isEqualTo(Answer.NOT_WAITING);
        verify(records).withheld(WS, review, BoardSilence.LEFT);
        verifyNoInteractions(store);
    }

    /** Each review of the board has its own record, and the older one comes first. */
    @Test
    void shouldGiveTheReviewsOfABoardOneAfterTheOther() {
        var newer = UUID.randomUUID();
        reviewed(newer, 10, strength("The route has a fallback", found.boardVersion()));
        when(requesters.ofBoard(WS, ITEM)).thenReturn(List.of(newer, review));
        open.add(newer);

        assertThat(desk.requester(WS, ITEM)).contains(new BoardReviewRequesters.Requester(9L, true));
        assertThat(desk.write(WS, ITEM, words(read(), "Add a route"))).isEqualTo(Answer.DONE);
        assertThat(read().review()).isEqualTo(newer);
        assertThat(desk.requester(WS, ITEM)).contains(new BoardReviewRequesters.Requester(10L, true));

        // The turn still ends after the last decision, for the person who asked last.
        desk.leave(WS, ITEM, newer);
        assertThat(desk.requester(WS, ITEM)).contains(new BoardReviewRequesters.Requester(10L, true));
    }

    @Test
    void shouldWorkForNobodyWhenTheItemIsNoBoard() {
        when(requesters.ofBoard(WS, 14)).thenReturn(List.of());
        assertThat(desk.requester(WS, 14)).isEmpty();
        assertThat(desk.waiting(WS, 14)).isNull();
        assertThat(desk.leave(WS, 14, review)).as("a review of another item").isEqualTo(Answer.NOT_WAITING);
        verifyNoInteractions(records);
    }

    /** The choice of the person who asked decides whether a model may read the board. */
    @Test
    void shouldEndTheFeedbackWhenThePersonWhoAskedNoLongerPermitsIt() {
        var words = words(read(), "Add a route");
        when(members.mayServeHeld(any())).thenReturn(new ServingAnswer.Ended(ServingAnswer.EndReason.NO_AI));
        assertThat(desk.write(WS, ITEM, words)).isEqualTo(Answer.NOT_WAITING);
        verify(records).withheld(WS, review, BoardSilence.NOT_ADMITTED);
        verifyNoInteractions(store);
    }

    @Test
    void shouldDecideNothingWhileTheWorkspaceIsBusy() {
        when(context.tryShare(WS)).thenReturn(false);
        assertThatThrownBy(() -> desk.waiting(WS, ITEM)).isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(records);
    }

    /** Each statement was withdrawn, or the review answered its questions without a Finding. */
    @Test
    void shouldSayNothingWhenTheReviewHasNoFinding() {
        when(findings.ofReview(WS, ITEM, review)).thenReturn(List.of());
        assertThat(desk.waiting(WS, ITEM)).isNull();
        verify(records).withheld(WS, review, BoardSilence.NOTHING_TO_SAY);
    }

    /** The Workflow was turned off while the session wrote, and another Workflow still has something to say. */
    @Test
    void shouldTellNothingOfAWorkflowThatIsOff() {
        var other = problem("The form has no owner", UUID.randomUUID());
        when(findings.ofReview(WS, ITEM, review)).thenReturn(List.of(found, other));
        var words = words(read(), "Add a route");
        when(stopped.among(eq(WS), any())).thenReturn(Set.of(found.versionId()));
        assertThat(desk.write(WS, ITEM, words)).isEqualTo(Answer.CHANGED);
        assertThat(read().packet()).contains(other.statement()).doesNotContain(found.statement());

        when(stopped.among(eq(WS), any())).thenReturn(Set.of(found.versionId(), other.versionId()));
        assertThat(desk.waiting(WS, ITEM)).isNull();
        verify(records).withheld(WS, review, BoardSilence.WORKFLOW_OFF);
        verifyNoInteractions(store);
    }

    @Test
    void shouldEndFeedbackThatNoSessionDecidedInTime() {
        when(workspaces.allIds()).thenReturn(List.of(WS));
        when(waiting.dueSince(WS, NOW.minus(BoardFeedbackOverdue.OVERDUE))).thenReturn(List.of(review));
        var overdue = new BoardFeedbackOverdue(
                mock(OwnerScope.class),
                workspaces,
                reviews,
                waiting,
                records,
                transactions,
                Clock.fixed(NOW, ZoneOffset.UTC));
        overdue.end();
        overdue.end();
        verify(records).withheld(WS, review, BoardSilence.TIMED_OUT);
    }

    @Test
    void shouldEndOverdueFeedbackWhenAnotherWorkspaceAndAnotherReviewFail() {
        UUID broken = UUID.randomUUID();
        when(workspaces.allIds()).thenReturn(List.of(WS + 1, WS));
        var before = NOW.minus(BoardFeedbackOverdue.OVERDUE);
        when(waiting.dueSince(WS + 1, before)).thenThrow(new IllegalStateException("workspace"));
        when(waiting.dueSince(WS, before)).thenReturn(List.of(broken, review));
        when(reviews.hold(WS, broken)).thenThrow(new IllegalStateException("review"));

        new BoardFeedbackOverdue(
                        mock(OwnerScope.class),
                        workspaces,
                        reviews,
                        waiting,
                        records,
                        transactions,
                        Clock.fixed(NOW, ZoneOffset.UTC))
                .end();

        verify(records).withheld(WS, review, BoardSilence.TIMED_OUT);
    }
}
