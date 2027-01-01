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
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionName;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionOutcome;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionPerformer.Target;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionReceipts.Receipt;
import de.tum.cit.aet.hephaestus.context.commands.declared.DeclaredActions;
import de.tum.cit.aet.hephaestus.context.commands.declared.DeclaredActions.Address;
import de.tum.cit.aet.hephaestus.context.commands.declared.DeclaredActions.Proposal;
import de.tum.cit.aet.hephaestus.context.commands.declared.DeclaredActions.Proposed;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.Evidence;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.PointsOnWork.Point;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.PointsOnWork.Points;
import de.tum.cit.aet.hephaestus.mentoring.conversations.provenance.ProvenanceRecord;
import de.tum.cit.aet.hephaestus.mentoring.conversations.provenance.ProvenanceSigner;
import de.tum.cit.aet.hephaestus.mentoring.together.Answer;
import de.tum.cit.aet.hephaestus.mentoring.together.EntryKey;
import de.tum.cit.aet.hephaestus.mentoring.together.Intent;
import de.tum.cit.aet.hephaestus.mentoring.together.ItemPlans;
import de.tum.cit.aet.hephaestus.mentoring.together.ItemSends;
import de.tum.cit.aet.hephaestus.mentoring.together.ItemSends.Go;
import de.tum.cit.aet.hephaestus.mentoring.together.ItemSends.Saved;
import de.tum.cit.aet.hephaestus.mentoring.together.ItemSends.Send;
import de.tum.cit.aet.hephaestus.mentoring.together.ItemSends.Start;
import de.tum.cit.aet.hephaestus.mentoring.together.OnWork;
import de.tum.cit.aet.hephaestus.mentoring.together.OnWork.Asked;
import de.tum.cit.aet.hephaestus.mentoring.together.OnWork.Request;
import de.tum.cit.aet.hephaestus.mentoring.together.Picture;
import de.tum.cit.aet.hephaestus.mentoring.together.Place;
import de.tum.cit.aet.hephaestus.mentoring.together.RefusedRequests;
import de.tum.cit.aet.hephaestus.mentoring.together.RefusedRequests.Refusal;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.reviews.contract.AdmittedFindings.Quote;
import de.tum.cit.aet.hephaestus.reviews.contract.AdmittedFindings.Said;
import de.tum.cit.aet.hephaestus.reviews.review.DeliveryTarget;
import de.tum.cit.aet.hephaestus.reviews.review.FeedbackReviews;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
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
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.node.MissingNode;

/** Who decides, who carries out and who ends a text on the work: the session, the outbox, and the receipt in the plan. */
class WorkDoorTest extends BaseUnitTest {
    private static final long WS = 11;
    private static final long ITEM = 22;
    private static final String MODEL = "writer-1";
    private static final Instant NOW = Instant.parse("2026-12-31T10:00:00Z");
    private static final Instant REVIEWED = Instant.parse("2026-12-30T10:00:00Z");

    private final PointsOnWork points = mock(PointsOnWork.class);
    private final ItemPlans plans = mock(ItemPlans.class);
    private final ItemSends sends = mock(ItemSends.class);
    private final RefusedRequests refused = mock(RefusedRequests.class);
    private final DeclaredActions actions = mock(DeclaredActions.class);
    private final FeedbackReviews reviews = mock(FeedbackReviews.class);
    private final FeedbackGate gate = mock(FeedbackGate.class);
    private final Evidence evidence = mock(Evidence.class);
    private final ProvenanceSigner provenance = mock(ProvenanceSigner.class);
    private final BoardFeedbackDoor boards = mock(BoardFeedbackDoor.class);
    private final WorkDoor door = new WorkDoor(
            points,
            plans,
            sends,
            refused,
            actions,
            reviews,
            new SendVersions(reviews, gate, evidence),
            provenance,
            mock(FeedbackDecisions.class),
            boards,
            mock(OwnerScope.class),
            Clock.fixed(NOW, ZoneOffset.UTC),
            mock(SessionComments.class));

    private final UUID review = UUID.randomUUID();
    private final EntryKey entry = new EntryKey(UUID.randomUUID(), "33", Place.WORK);
    private final Address address = new Address(IntegrationKind.GITHUB, new Target(WS, 8, "github.pull_request", "7"));

    WorkDoorTest() {
        lenient().when(sends.repeated(anyLong(), anyLong(), any())).thenReturn(Optional.empty());
        lenient().when(sends.find(anyLong(), any())).thenReturn(Optional.empty());
        lenient().when(actions.address(WS, ITEM)).thenReturn(Optional.of(address));
        lenient().when(actions.propose(any())).thenReturn(new Proposed.Accepted("w1", ActionOutcome.PENDING));
        lenient()
                .when(sends.send(eq(WS), eq(ITEM), any()))
                .thenAnswer(call -> new Answer.Done<>(5L, intent(call.<Send>getArgument(2))));
        lenient()
                .when(sends.notAllowed(eq(WS), eq(ITEM), any(), any()))
                .thenAnswer(call -> new Answer.Refused<Intent>(
                        Answer.Reason.NOT_ALLOWED, 5L, List.of(), call.<String>getArgument(3)));
        lenient().when(points.hold(eq(WS), any())).thenReturn(new Points(Map.of(), Map.of()));
        lenient().when(provenance.sign(any(), any(), any(), any())).thenAnswer(call -> {
            ProvenanceRecord.Kind kind = call.getArgument(0);
            String text = call.getArgument(1);
            String model = call.getArgument(2);
            return new ProvenanceSigner.Signed(
                    new ProvenanceRecord(UUID.randomUUID(), "issuer", "1", model, call.getArgument(3), kind, "hash"),
                    kind + " " + text + " by " + model);
        });
    }

    @Test
    void shouldSignTheTextWithTheModelOfTheSession() {
        allowed();
        say(send(Intent.Kind.TELL, List.of(entry), List.of()), Map.of("text", "words"));
        assertThat(proposed().provenance().sign("words")).isEqualTo("FEEDBACK words by " + MODEL);
    }

    @Test
    void shouldProposeTheTextOnTheReviewedVersionWithTheQuotesOfItsPoints() {
        allowed();

        assertThat(say(send(Intent.Kind.TELL, List.of(entry), List.of()), Map.of("text", "words", "head", "forged")))
                .isInstanceOf(Answer.Done.class);

        var proposal = proposed();
        assertThat(proposal.inputs()).isEqualTo(Map.of("text", "words", "head", "abc", "base", "def"));
        assertThat(proposal.quotes()).containsExactly("quoted line");
        assertThat(proposal.key()).isEqualTo("w1");
        assertThat(proposal.causeAt()).isEqualTo(REVIEWED);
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
        when(actions.heldBack(before)).thenReturn(true);

        var view = door.view(WS, ITEM, picture());

        assertThat(view.findings()).containsOnlyKeys(entry.problem());
        assertThat(view.blocked()).containsExactly(Map.entry(old, WorkDoor.HELD_BACK));
    }

    /** Silent mode can have held back the text of the older result, and a newer result must not carry it along. */
    @Test
    void shouldNameTheOldestCheckThatTheTextTellsAsTheCause() {
        var other = new EntryKey(UUID.randomUUID(), "33", Place.WORK);
        allowed(Map.of(
                entry,
                new Point(said(review, REVIEWED), "Handles errors", true),
                other,
                new Point(said(UUID.randomUUID(), REVIEWED.minusSeconds(60)), "Handles errors", true)));

        say(send(Intent.Kind.TELL, List.of(entry, other), List.of()), Map.of("text", "words"));

        assertThat(proposed().inputs()).as("the version of the newest review").containsEntry("head", "abc");
        assertThat(proposed().causeAt()).isEqualTo(REVIEWED.minusSeconds(60));
    }

    @Test
    void shouldSendNothingTwiceForOneKey() {
        var first = new Answer.Done<>(4L, intent(send(Intent.Kind.TELL, List.of(entry), List.of())));
        when(sends.repeated(WS, ITEM, "w1")).thenReturn(Optional.of(first));

        assertThat(say(send(Intent.Kind.TELL, List.of(entry), List.of()), Map.of("text", "words")))
                .isSameAs(first);

        verify(sends, never()).send(anyLong(), anyLong(), any());
        verify(actions, never()).propose(any());
    }

    @Test
    void shouldGiveTheReasonAndSaveNothingWhenAPointMayNotBeWritten() {
        when(points.hold(eq(WS), any()))
                .thenReturn(new Points(Map.of(), Map.of(entry, "the practice gives no feedback on the work")));

        refused(
                say(send(Intent.Kind.TELL, List.of(entry), List.of()), Map.of("text", "words")),
                "the practice gives no feedback on the work");
    }

    @Test
    void shouldRefuseATextThatTellsNothingAndAnswersNobody() {
        refused(
                say(send(Intent.Kind.TELL, List.of(), List.of("thread:44")), Map.of("text", "words")),
                "a text tells an entry of the plan, or it answers a person who asked and has no answer yet");
    }

    @Test
    void shouldAnswerAPersonWhoAskedAndHasNoAnswer() {
        when(plans.has(WS, ITEM, "asked:GITHUB:44")).thenReturn(true);
        refusedRequest();
        when(gate.version(WS, ITEM)).thenReturn(Optional.of(new ItemVersion("version now", null)));
        when(evidence.place(WS, ITEM, "version now", null)).thenReturn(Optional.of(place(null, "now")));

        say(send(Intent.Kind.TELL, List.of(), List.of("thread:44")), Map.of("text", "words"));

        assertThat(proposed().inputs()).isEqualTo(Map.of("text", "words", "head", "now", "replyTo", "44"));
        assertThat(proposed().causeAt()).as("the time of the request").isEqualTo(NOW.minusSeconds(60));
    }

    @Test
    void shouldSendNothingWhenTheVersionNamesNoCommit() {
        allowed();
        when(evidence.place(WS, ITEM, "version reviewed", "def")).thenReturn(Optional.of(place("def", null)));

        refused(
                say(send(Intent.Kind.TELL, List.of(entry), List.of()), Map.of("text", "words")),
                "Hephaestus cannot read the work now");
    }

    @Test
    void shouldSendTheFixedTextOnceWhenTheSessionDecidesToAnswerARefusedRequest() {
        refusedRequest();
        when(plans.has(WS, ITEM, "asked:GITHUB:44")).thenReturn(true);
        when(gate.version(WS, ITEM)).thenReturn(Optional.of(new ItemVersion("version now", null)));
        when(evidence.place(WS, ITEM, "version now", null)).thenReturn(Optional.of(place(null, "now")));

        door.answer(WS, ITEM, "asked:GITHUB:44", true);

        assertThat(proposed().key()).isEqualTo("asked:GITHUB:44");
        assertThat(proposed().provenance().sign("fixed")).isEqualTo("FEEDBACK fixed by null");
        assertThat(proposed().causeAt()).as("the time of the request").isEqualTo(NOW.minusSeconds(60));
        assertThat(proposed().inputs())
                .isEqualTo(Map.of(
                        "text",
                        "Hephaestus did not start a review: no practice reviews this pull request.",
                        "head",
                        "now",
                        "replyTo",
                        "44"));

        // The retry of a decision finds the send.
        when(sends.find(WS, "asked:GITHUB:44")).thenReturn(Optional.of(new Saved(ITEM, Intent.Kind.TELL, List.of())));
        door.answer(WS, ITEM, "asked:GITHUB:44", true);

        assertThat(door.asked(WS, ITEM).requests()).isEmpty();
        verify(actions, times(1)).propose(any());
        verify(refused, never()).leave(anyLong(), anyLong(), any(), any());
    }

    @Test
    void shouldSendNothingAndKeepItWhenTheSessionDecidesForNoAnswer() {
        refusedRequest();

        door.answer(WS, ITEM, "asked:GITHUB:44", false);

        verify(refused).leave(eq(WS), eq(ITEM), any(), eq("Hephaestus may not comment on the work now"));
        verify(sends, never()).send(anyLong(), anyLong(), any());
        verify(actions, never()).propose(any());
    }

    @Test
    void shouldKeepWhyTheAnswerCouldNotBeSent() {
        refusedRequest();
        when(plans.has(WS, ITEM, "asked:GITHUB:44")).thenReturn(true);
        when(gate.version(WS, ITEM)).thenReturn(Optional.empty());

        door.answer(WS, ITEM, "asked:GITHUB:44", true);

        verify(refused).leave(eq(WS), eq(ITEM), any(), eq("Hephaestus cannot read the work now"));
        verify(actions, never()).propose(any());
    }

    @Test
    void shouldNotAnswerARequestThatIsTooOld() {
        refusedRequest(NOW.minus(Duration.ofMinutes(30)));
        when(refused.readWith(WS, ITEM)).thenReturn(Optional.of(5L));

        assertThat(door.asked(WS, ITEM)).isEqualTo(new Asked(List.of(new Request("asked:GITHUB:44", false)), 5L));
        // The session read the offer before the time was over.
        door.answer(WS, ITEM, "asked:GITHUB:44", true);

        verify(refused).leave(eq(WS), eq(ITEM), any(), eq("the request is too old for an answer"));
        verify(actions, never()).propose(any());
    }

    @Test
    void shouldHoldThePlanBeforeItLooksForAnEarlierAnswer() {
        when(plans.has(WS, ITEM, "asked:GITHUB:44")).thenReturn(true);

        say(send(Intent.Kind.TELL, List.of(), List.of("thread:44")), Map.of("text", "words"));

        var order = inOrder(points, plans, sends);
        order.verify(points).hold(eq(WS), any());
        order.verify(plans).hold(WS, ITEM);
        order.verify(sends).unanswered(WS, ITEM, "44");
    }

    @Test
    void shouldRefuseATextToAPersonWhoseRequestGetsNoAnswer() {
        when(plans.has(WS, ITEM, "asked:GITHUB:44")).thenReturn(true);
        when(refused.left(WS, ITEM, "asked:GITHUB:44")).thenReturn(true);
        lenient().when(sends.unanswered(WS, ITEM, "44")).thenReturn(true);

        refused(
                say(send(Intent.Kind.TELL, List.of(), List.of("thread:44")), Map.of("text", "words")),
                "a text tells an entry of the plan, or it answers a person who asked and has no answer yet");
    }

    @Test
    void shouldGiveTheFirstAnswerToTheSameTextThatWaitedForIt() {
        var first = new Answer.Done<>(4L, intent(send(Intent.Kind.TELL, List.of(), List.of("thread:44"))));
        when(plans.hold(WS, ITEM)).thenAnswer(_ -> {
            when(sends.repeated(WS, ITEM, "w1")).thenReturn(Optional.of(first));
            return 5L;
        });

        assertThat(say(send(Intent.Kind.TELL, List.of(), List.of("thread:44")), Map.of("text", "words")))
                .isSameAs(first);

        verify(actions, never()).propose(any());
    }

    @Test
    void shouldOnlyShowARefusedRequestUntilTheSessionDecides() {
        refusedRequest();
        when(refused.readWith(WS, ITEM)).thenReturn(Optional.of(5L));

        assertThat(door.asked(WS, ITEM)).isEqualTo(new Asked(List.of(new Request("asked:GITHUB:44", false)), 5L));

        verify(sends, never()).send(anyLong(), anyLong(), any());
        verify(refused, never()).leave(anyLong(), anyLong(), any(), any());
        verify(actions, never()).propose(any());
    }

    private void refusedRequest() {
        refusedRequest(NOW.minusSeconds(60));
    }

    private void refusedRequest(Instant at) {
        lenient()
                .when(refused.open(WS, ITEM))
                .thenReturn(
                        List.of(new Refusal("asked:GITHUB:44", "44", at, "no practice reviews this pull request.")));
        lenient().when(sends.unanswered(WS, ITEM, "44")).thenReturn(true);
        lenient().when(plans.hold(WS, ITEM)).thenReturn(5L);
    }

    @Test
    void shouldTakeBackOnlyWithACommentOfItsOwn() {
        refused(
                say(send(Intent.Kind.TAKE_BACK, List.of(entry), List.of()), Map.of("text", "words")),
                "what is taken back is an entry and the comment that told it");
    }

    @Test
    void shouldKeepTheReasonOfTheToolInThePlan() {
        allowed();
        when(actions.propose(any())).thenReturn(new Proposed.Refused("The workspace switched the action off."));

        say(send(Intent.Kind.TELL, List.of(entry), List.of()), Map.of("text", "words"));

        verify(sends).refusedAtOnce(WS, ITEM, "w1", "The workspace switched the action off.");
    }

    @Test
    void shouldAskAgainBeforeTheWriteWhetherThePointMayBeWritten() {
        saved();
        when(points.hold(eq(WS), any())).thenReturn(new Points(Map.of(), Map.of(entry, "the work is gone")));

        assertThat(door.mayStart(WS, "w1")).isFalse();

        verify(sends, never()).attempt(anyLong(), anyLong(), any());
    }

    @Test
    void shouldLetThePlanStopAWrite() {
        saved();
        when(sends.attempt(WS, ITEM, "w1")).thenReturn(new Go(Start.STOPPED_BEFORE_A_TRY, null));
        assertThat(door.mayStart(WS, "w1")).isFalse();
        when(sends.attempt(WS, ITEM, "w1")).thenReturn(new Go(Start.GO, null));
        assertThat(door.mayStart(WS, "w1")).isTrue();
    }

    @Test
    void shouldNotWriteATextWhoseSendAnErasureDeleted() {
        assertThat(door.mayStart(WS, "w1")).isFalse();
    }

    @Test
    void shouldLetAnErasureTakeATextBack() {
        assertThat(door.mayStart(WS, "takeback:w1")).isTrue();
        door.ended(receipt("takeback:w1", ActionOutcome.CONFIRMED, "9", null));

        verify(sends, never()).receipt(anyLong(), anyLong(), any(), any(), any());
    }

    @Test
    void shouldEndTheSendWithWhatTheToolSaid() {
        saved();
        when(points.read(eq(WS), any())).thenReturn(new Points(Map.of(), Map.of()));

        door.ended(receipt("w1", ActionOutcome.FAILED, null, "The tool refused it."));
        verify(sends).failed(WS, ITEM, "w1", "The tool refused it.");
        door.ended(receipt("w1", ActionOutcome.UNCERTAIN, null, "unknown"));
        verify(sends).uncertain(WS, ITEM, "w1");
        door.ended(receipt("w1", ActionOutcome.NOT_ATTEMPTED, null, "It was too late."));
        verify(sends).notAttempted(WS, ITEM, "w1", "It was too late.");
    }

    @Test
    void shouldWriteNoEndOfASendThatAnErasureDeletedBeforeTheLock() {
        saved();
        when(sends.hold(WS, ITEM, "w1")).thenReturn(Optional.empty());

        door.ended(receipt("w1", ActionOutcome.CONFIRMED, "9", null));

        verify(sends, never()).receipt(anyLong(), anyLong(), any(), any(), any());
    }

    @Test
    void shouldOfferTheFeedbackOfABoardOnlyWhileAReviewWaits() {
        when(actions.address(WS, ITEM)).thenReturn(Optional.empty());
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
        verify(actions, never()).propose(any());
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

    private Answer<Intent> say(Send send, Map<String, String> inputs) {
        return door.say(WS, ITEM, send, "COMMENT", inputs, MODEL);
    }

    private void refused(Answer<Intent> answer, String why) {
        assertThat(answer)
                .isInstanceOfSatisfying(
                        Answer.Refused.class,
                        refused -> assertThat(refused.why()).isEqualTo(why));
        verify(sends, never()).send(anyLong(), anyLong(), any());
        verify(actions, never()).propose(any());
    }

    private Proposal proposed() {
        var proposal = ArgumentCaptor.forClass(Proposal.class);
        verify(actions).propose(proposal.capture());
        assertThat(proposal.getValue().name()).isEqualTo(new ActionName("COMMENT"));
        return proposal.getValue();
    }

    private void allowed() {
        allowed(Map.of(entry, new Point(said(review, REVIEWED), "Handles errors", true)));
    }

    private void allowed(Map<EntryKey, Point> told) {
        when(points.hold(eq(WS), any())).thenReturn(new Points(told, Map.of()));
        when(reviews.target(WS, review))
                .thenReturn(Optional.of(new DeliveryTarget(
                        ITEM,
                        "version reviewed",
                        "def",
                        ReviewOrigin.EVENT,
                        ReviewKind.ITEM,
                        MissingNode.getInstance())));
        lenient()
                .when(evidence.place(WS, ITEM, "version reviewed", "def"))
                .thenReturn(Optional.of(place("def", "abc")));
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

    private static Evidence.Place place(@Nullable String base, @Nullable String head) {
        return new Evidence.Place(8, "GITHUB", "https://github.com", "a/b#7", 9, base, head);
    }

    private void saved() {
        when(sends.find(WS, "w1")).thenReturn(Optional.of(new Saved(ITEM, Intent.Kind.TELL, List.of(entry))));
        lenient()
                .when(sends.hold(WS, ITEM, "w1"))
                .thenReturn(Optional.of(intent(send(Intent.Kind.TELL, List.of(entry), List.of()))));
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

    private static Receipt receipt(
            String key, ActionOutcome outcome, @Nullable String nativeId, @Nullable String reason) {
        return new Receipt(
                WS, key, IntegrationKind.GITHUB, new ActionName("COMMENT"), outcome, nativeId, reason, List.of());
    }
}
