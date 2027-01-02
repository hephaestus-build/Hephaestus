package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.Operation;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.State;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Principal;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.PointsOnWork.Point;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.PointsOnWork.Points;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Answer;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.EntryKey;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Intent;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemSends;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemSends.Saved;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemSends.Send;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.OnWork;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.OnWork.Asked;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.OnWork.Request;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Picture;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Place;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.RefusedRequests;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.RefusedRequests.Refusal;
import de.tum.cit.aet.hephaestus.platform.egress.SilentModeQuery;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.reviews.findings.contract.AdmittedFindings.Quote;
import de.tum.cit.aet.hephaestus.reviews.findings.contract.AdmittedFindings.Said;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.support.TransactionOperations;

/** Who decides about a text on the work, and how the door carries it to the comments or to the feedback of a board. */
class WorkDoorTest extends BaseUnitTest {
    private static final long WS = 11;
    private static final long ITEM = 22;
    private static final String MODEL = "writer-1";
    private static final String REQUEST = "asked:GITHUB:44";
    private static final String THREAD = "issue:44";
    private static final Instant NOW = Instant.parse("2026-12-31T10:00:00Z");
    private static final Instant REVIEWED = Instant.parse("2026-12-30T10:00:00Z");
    private static final String FIXED = "Hephaestus did not start a review: no practice reviews this pull request.";

    private final PointsOnWork points = mock(PointsOnWork.class);
    private final ItemPlans plans = mock(ItemPlans.class);
    private final ItemSends sends = mock(ItemSends.class);
    private final RefusedRequests refused = mock(RefusedRequests.class);
    private final BoardFeedbackDoor boards = mock(BoardFeedbackDoor.class);
    private final SessionComments comments = mock(SessionComments.class);
    private final SilentModeQuery silentMode = mock(SilentModeQuery.class);
    private final WorkDoor door = new WorkDoor(
            points,
            plans,
            sends,
            refused,
            boards,
            mock(OwnerScope.class),
            Clock.fixed(NOW, ZoneOffset.UTC),
            comments,
            silentMode,
            TransactionOperations.withoutTransaction());

    private final UUID review = UUID.randomUUID();
    private final EntryKey entry = new EntryKey(UUID.randomUUID(), "33", Place.WORK);

    WorkDoorTest() {
        lenient().when(silentMode.allowsSendFor(any())).thenReturn(true);
        lenient().when(sends.repeated(anyLong(), anyLong(), any())).thenReturn(Optional.empty());
        lenient().when(sends.find(anyLong(), any())).thenReturn(Optional.empty());
        lenient()
                .when(sends.send(eq(WS), eq(ITEM), any()))
                .thenAnswer(call -> new Answer.Done<>(5L, intent(call.<Send>getArgument(2))));
        lenient()
                .when(sends.notAllowed(eq(WS), eq(ITEM), any(), any()))
                .thenAnswer(call -> new Answer.Refused<Intent>(
                        Answer.Reason.NOT_ALLOWED, 5L, List.of(), call.<String>getArgument(3)));
    }

    @Test
    void shouldGiveNoWordsForAFindingThatSilentModeHeldBack() {
        var old = new EntryKey(UUID.randomUUID(), "33", Place.WORK);
        var before = REVIEWED.minusSeconds(60);
        when(points.read(eq(WS), any()))
                .thenReturn(new Points(
                        Map.of(
                                entry,
                                new Point(said(review, REVIEWED), "Handles errors", true),
                                old,
                                new Point(said(UUID.randomUUID(), before), "Handles errors", true)),
                        Map.of()));
        when(silentMode.allowsSendFor(before)).thenReturn(false);

        var view = door.view(WS, ITEM, picture());

        assertThat(view.findings()).containsOnlyKeys(entry.problem());
        assertThat(view.blocked()).containsExactly(Map.entry(old, WorkDoor.HELD_BACK));
    }

    @Test
    void shouldSendNothingTwiceForOneKey() {
        var first = new Answer.Done<>(4L, intent(send(Intent.Kind.TELL, List.of(entry), List.of())));
        when(sends.repeated(WS, ITEM, "w1")).thenReturn(Optional.of(first));

        assertThat(door.say(WS, ITEM, send(Intent.Kind.TELL, List.of(entry), List.of()), "comment", Map.of(), MODEL))
                .isSameAs(first);

        verify(comments, never()).send(anyLong(), anyLong(), any(), any(), any(), any());
    }

    /** The provider is asked first. A transaction that waits for it would hold the plan. */
    @Test
    void shouldAnswerARefusedRequestInItsThread() {
        refusedRequest();
        var place = place();
        when(comments.current(WS, ITEM, Optional.of(THREAD), FIXED, "")).thenReturn(Optional.of(place));

        door.answer(WS, ITEM, REQUEST, true);

        var order = inOrder(comments, plans);
        order.verify(comments).current(WS, ITEM, Optional.of(THREAD), FIXED, "");
        order.verify(plans).hold(WS, ITEM);
        order.verify(comments).answer(place, refusal(NOW.minusSeconds(60)), FIXED, 5L);
        verify(refused, never()).leave(anyLong(), anyLong(), any(), any());
    }

    @Test
    void shouldAnswerARefusedRequestOnlyOnce() {
        refusedRequest();
        when(sends.find(WS, REQUEST)).thenReturn(Optional.of(new Saved(ITEM, Intent.Kind.TELL, List.of())));

        door.answer(WS, ITEM, REQUEST, true);

        assertThat(door.asked(WS, ITEM).requests()).isEmpty();
        verify(comments, never()).answer(any(), any(), any(), anyLong());
        verify(refused, never()).leave(anyLong(), anyLong(), any(), any());
    }

    @Test
    void shouldKeepWhyARequestGetsNoAnswer() {
        refusedRequest();
        door.answer(WS, ITEM, REQUEST, false);
        verify(refused).leave(eq(WS), eq(ITEM), any(), eq("Hephaestus may not comment on the work now"));

        when(comments.current(WS, ITEM, Optional.of(THREAD), FIXED, "")).thenReturn(Optional.empty());
        door.answer(WS, ITEM, REQUEST, true);
        verify(refused).leave(eq(WS), eq(ITEM), any(), eq("Hephaestus cannot read the work now"));

        when(comments.current(WS, ITEM, Optional.of(THREAD), FIXED, "")).thenReturn(Optional.of(place()));
        when(comments.answer(any(), any(), any(), anyLong())).thenReturn("the plan changed");
        door.answer(WS, ITEM, REQUEST, true);
        verify(refused).leave(eq(WS), eq(ITEM), any(), eq("the plan changed"));
    }

    @Test
    void shouldNotAnswerARequestFromASilentTime() {
        refusedRequest();
        when(silentMode.allowsSendFor(NOW.minusSeconds(60))).thenReturn(false);
        when(comments.current(WS, ITEM, Optional.of(THREAD), FIXED, "")).thenReturn(Optional.of(place()));

        door.answer(WS, ITEM, REQUEST, true);

        verify(refused).leave(eq(WS), eq(ITEM), any(), eq("Hephaestus may not comment on the work now"));
        verify(comments, never()).answer(any(), any(), any(), anyLong());
    }

    @Test
    void shouldNotAnswerARequestThatIsTooOld() {
        refusedRequest(NOW.minus(Duration.ofMinutes(30)));
        when(refused.readWith(WS, ITEM)).thenReturn(Optional.of(5L));

        assertThat(door.asked(WS, ITEM)).isEqualTo(new Asked(List.of(new Request(REQUEST, false)), 5L));
        // The session read the offer before the time was over.
        door.answer(WS, ITEM, REQUEST, true);

        verify(refused).leave(eq(WS), eq(ITEM), any(), eq("the request is too old for an answer"));
        verify(comments, never()).answer(any(), any(), any(), anyLong());
    }

    @Test
    void shouldOfferAnAnswerOnlyWhereTheIntegrationReplies() {
        refusedRequest();
        when(comments.offers(WS, ITEM)).thenReturn(List.of(offer(Operation.COMMENT)));
        assertThat(door.asked(WS, ITEM).requests()).containsExactly(new Request(REQUEST, false));

        when(comments.offers(WS, ITEM)).thenReturn(List.of(offer(Operation.REPLY)));
        assertThat(door.asked(WS, ITEM).requests()).containsExactly(new Request(REQUEST, true));
    }

    @Test
    void shouldOfferTheFeedbackOfABoardOnlyWhileAReviewWaits() {
        assertThat(door.offers(WS, ITEM)).isEmpty();

        when(boards.waiting(WS, ITEM)).thenReturn(new BoardFeedbackDoor.Waiting(review, "rules", "{}", "seen"));
        assertThat(door.offers(WS, ITEM))
                .extracting(OnWork.Offer::name)
                .containsExactly("BOARD_FEEDBACK", "NO_BOARD_FEEDBACK");
    }

    @Test
    void shouldStoreTheFeedbackThatTheSessionOfTheBoardGivesAndSendNothingToATool() {
        onABoard();
        when(boards.write(eq(WS), eq(ITEM), any())).thenReturn(BoardFeedbackDoor.Answer.DONE);

        assertThat(onBoard("BOARD_FEEDBACK", Map.of("packet", review + ":seen", "citations", "[\"o1\", \"o2\"]")))
                .isInstanceOf(Answer.Done.class);

        var words = ArgumentCaptor.forClass(BoardFeedbackDoor.Words.class);
        verify(boards).write(eq(WS), eq(ITEM), words.capture());
        assertThat(words.getValue())
                .usingRecursiveComparison()
                .ignoringFields("request")
                .isEqualTo(new BoardFeedbackDoor.Words(
                        words.getValue().request(), review, "seen", "words", List.of("o1", "o2")));
        verify(sends).receipt(WS, ITEM, "w1", review.toString(), List.of());
        verify(comments, never()).send(anyLong(), anyLong(), any(), any(), any(), any());
    }

    @Test
    void shouldStoreNoFeedbackWhenTheSessionOfTheBoardDecidesToSayNothing() {
        onABoard();
        when(boards.leave(WS, ITEM, review)).thenReturn(BoardFeedbackDoor.Answer.DONE);

        assertThat(onBoard("NO_BOARD_FEEDBACK", Map.of("packet", review + ":seen")))
                .isInstanceOf(Answer.Done.class);

        verify(boards, never()).write(anyLong(), anyLong(), any());
        verify(sends).receipt(WS, ITEM, "w1", review.toString(), List.of());
    }

    @Test
    void shouldRefuseTheFeedbackOfABoardWhoseResultsChanged() {
        when(plans.picture(WS, ITEM)).thenReturn(picture());
        when(boards.write(eq(WS), eq(ITEM), any())).thenReturn(BoardFeedbackDoor.Answer.CHANGED);

        refused(
                onBoard("BOARD_FEEDBACK", Map.of("packet", review + ":old", "citations", "o1")),
                "the results of the board changed: read the packet again");
        refused(
                onBoard("NO_BOARD_FEEDBACK", Map.of("packet", "forged")),
                "the input packet has to be exactly the one that the action names");
    }

    @Test
    void shouldDecideAboutABoardOnlyOnceForOneKey() {
        var first = new Answer.Done<>(4L, intent(send(Intent.Kind.TELL, List.of(), List.of())));
        when(sends.repeated(WS, ITEM, "w1")).thenReturn(Optional.of(first));

        assertThat(onBoard("BOARD_FEEDBACK", Map.of("packet", review + ":seen")))
                .isSameAs(first);

        verify(boards, never()).write(anyLong(), anyLong(), any());
    }

    /** The exception rolls the stored feedback back, and the runtime asks again with the same key. */
    @Test
    void shouldUndoTheFeedbackOfABoardWhenItsPlanChangedMeanwhile() {
        when(plans.picture(WS, ITEM)).thenReturn(picture());
        when(boards.write(eq(WS), eq(ITEM), any())).thenReturn(BoardFeedbackDoor.Answer.DONE);
        when(sends.send(eq(WS), eq(ITEM), any()))
                .thenReturn(new Answer.Refused<>(Answer.Reason.STALE, 6L, List.of(), null));

        assertThatThrownBy(() -> onBoard("BOARD_FEEDBACK", Map.of("packet", review + ":seen", "citations", "o1")))
                .isInstanceOf(IllegalStateException.class);
        verify(sends, never()).receipt(anyLong(), anyLong(), any(), any(), any());
    }

    private void refusedRequest() {
        refusedRequest(NOW.minusSeconds(60));
    }

    private void refusedRequest(Instant at) {
        lenient().when(refused.open(WS, ITEM)).thenReturn(List.of(refusal(at)));
        lenient().when(plans.hold(WS, ITEM)).thenReturn(5L);
    }

    private static Refusal refusal(Instant at) {
        return new Refusal(REQUEST, THREAD, at, "no practice reviews this pull request.");
    }

    private static OnWork.Current place() {
        return new OnWork.Current(
                new Principal(WS, 8, 3, "github", "team", "bot"),
                ITEM,
                Optional.of(THREAD),
                new State(new ProviderVersion("head"), "readers", "last", "open"),
                List.of(),
                Set.of(),
                "");
    }

    private static OnWork.Offer offer(Operation operation) {
        return new OnWork.Offer("act", "words", List.of(), List.of(), Optional.of(operation), Set.of());
    }

    private static Picture picture() {
        return new Picture(9, "r1", List.of(), List.of());
    }

    private void onABoard() {
        when(plans.picture(WS, ITEM)).thenReturn(picture());
        when(sends.repeated(WS, ITEM, "w1"))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(new Answer.Done<>(7L, intent(send(Intent.Kind.TELL, List.of(), List.of())))));
    }

    private Answer<Intent> onBoard(String action, Map<String, String> inputs) {
        return door.say(WS, ITEM, send(Intent.Kind.TELL, List.of(), List.of()), action, inputs, MODEL);
    }

    private void refused(Answer<Intent> answer, String why) {
        assertThat(answer)
                .isInstanceOfSatisfying(
                        Answer.Refused.class,
                        refused -> assertThat(refused.why()).isEqualTo(why));
        verify(sends, never()).send(anyLong(), anyLong(), any());
    }

    private static Said said(UUID review, Instant at) {
        return new Said(
                UUID.randomUUID(),
                UUID.randomUUID(),
                review,
                at,
                1,
                33L,
                "AUTHOR",
                true,
                "MAJOR",
                "The upload has no error path.",
                null,
                null,
                List.of(new Quote("src/a.ts", 3, "quoted line")));
    }

    private static Send send(Intent.Kind kind, List<EntryKey> covers, List<String> grounds) {
        return new Send("w1", "shared:" + ITEM, kind, covers, grounds, 5, "words", List.of(), Map.of(), Set.of());
    }

    private static Intent intent(Send send) {
        return new Intent(
                send.key(),
                send.by(),
                send.kind(),
                send.covers(),
                List.of(),
                send.dependsOn(),
                send.seen(),
                Intent.State.SAVED,
                null,
                null);
    }
}
