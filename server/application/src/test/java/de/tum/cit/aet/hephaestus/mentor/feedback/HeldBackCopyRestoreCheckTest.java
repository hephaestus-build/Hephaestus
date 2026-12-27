package de.tum.cit.aet.hephaestus.mentor.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.delivery.action.ActionResult;
import de.tum.cit.aet.hephaestus.delivery.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.delivery.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.delivery.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.delivery.action.DeliveryMarkers;
import de.tum.cit.aet.hephaestus.delivery.action.RestoreCheckStore;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendState;
import de.tum.cit.aet.hephaestus.delivery.spi.WorkCopyGenerations;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.platform.egress.SilentModeQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A mark or a removal request holds back a copy that a send after the recovery point can have posted. A mark that is
 * removed while the check is pending changes no copy. The end of the check does.
 */
class HeldBackCopyRestoreCheckTest extends AbstractFeedbackRestoreIntegrationTest {
    private static final String TARGET = "github:123#31";
    private static final String EARLIER_WORDS = "The words that are on the work";

    @Test
    void shouldPostOnlyTheNoteThatWasNeverPostedWhenTheCheckFindsTheOtherCopies() {
        prepareSeparateSupport(negativeResult());
        UUID markId = mark(supportingResult.getId());
        UUID send = leaveTheSendToItsCheck();
        var posted = List.of(onTheWork(children().get(0)), onTheWork(children().get(2)));
        markHistory(TARGET, posted);
        var end = settle(send, () -> {});

        remove(markId);
        assertThat(children().get(1).getState()).isEqualTo(FeedbackCopyState.WITHHELD);
        end.run();

        assertThat(action(send)).containsEntry("restore_outcome", "FOUND");
        assertThat(children())
                .extracting(FeedbackCopy::getState)
                .containsExactly(FeedbackCopyState.POSTED, FeedbackCopyState.PLANNED, FeedbackCopyState.POSTED);
        // The check read all of the work, so the new send needs no check of its own.
        assertThat(liveSends())
                .singleElement()
                .satisfies(id -> assertThat(action(id)).containsEntry("restore_outcome", null));
        liftAndSend();
        assertThat(children()).extracting(FeedbackCopy::getState).containsOnly(FeedbackCopyState.POSTED);
        assertThat(provider.summaryCreates).isZero();
        assertThat(provider.noteCreates).isOne();
    }

    /** The post of the note is newer than the backup, and the mark is newer than the restore. */
    @Test
    void shouldNotPostANoteAgainThatTheCheckFindsBesideTheOtherCopies() {
        prepareSeparateSupport(negativeResult());
        UUID markId = mark(supportingResult.getId());
        UUID send = leaveTheSendToItsCheck();
        markHistory(TARGET, children().stream().map(this::onTheWork).toList());
        var end = settle(send, () -> {});

        remove(markId);
        end.run();

        assertThat(action(send)).containsEntry("restore_outcome", "FOUND");
        assertThat(children()).extracting(FeedbackCopy::getState).containsOnly(FeedbackCopyState.POSTED);
        assertThat(liveSends()).isEmpty();
    }

    @Test
    void shouldTakeANoteBackThatTheCheckFindsWhileItsMarkStands() {
        prepareSeparateSupport(negativeResult());
        mark(supportingResult.getId());
        UUID send = leaveTheSendToItsCheck();
        markHistory(TARGET, children().stream().map(this::onTheWork).toList());

        settle(send, () -> {}).run();

        assertThat(children().get(1).getState()).isEqualTo(FeedbackCopyState.POSTED);
        assertThat(liveSends())
                .singleElement()
                .satisfies(id -> assertThat(action(id)).containsEntry("kind", "RETRACT_FEEDBACK"));
    }

    /** A mark was removed after the backup, so a later send of the same feedback posted the note. */
    @Test
    void shouldNotPostANoteAgainThatALaterSendOfItsFeedbackPosted() {
        prepareSeparateSupport(negativeResult());
        UUID markId = mark(supportingResult.getId());
        UUID send = leaveTheSendToItsCheck();
        markHistory(TARGET, withALaterNote(basis.findProblemIds(workspace.getId(), feedbackId)));
        var end = settle(send, () -> {});

        remove(markId);
        end.run();

        assertThat(action(send)).containsEntry("restore_outcome", "FOUND");
        assertThat(children()).extracting(FeedbackCopy::getState).containsOnly(FeedbackCopyState.POSTED);
        assertThat(liveSends()).isEmpty();
    }

    /** The post of the note is newer than the backup, and the developer asked to remove it after the restore. */
    @Test
    void shouldTakeANoteBackThatTheDeveloperAskedToRemove() {
        prepareSeparateSupport(negativeResult());
        askToRemove(children().get(1));
        assertThat(children().get(1).getStopReason()).isEqualTo(FeedbackStopReason.REACTED_DISAGREE);
        UUID send = leaveTheSendToItsCheck();
        markHistory(TARGET, children().stream().map(this::onTheWork).toList());

        settle(send, () -> {}).run();

        assertThat(children().get(1).getState()).isEqualTo(FeedbackCopyState.POSTED);
        assertThat(liveSends())
                .singleElement()
                .satisfies(id -> assertThat(action(id)).containsEntry("kind", "RETRACT_FEEDBACK"));
    }

    /** A later send posted all copies. The edit of the found comments takes only the copies that this send plans. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldEditTheFoundCommentsBesideAHeldBackNote(boolean ownNote) {
        prepareSeparateSupport(negativeResult());
        mark(supportingResult.getId());
        UUID send = findOnlyLaterComments(
                ownNote ? basis.findProblemIds(workspace.getId(), feedbackId) : List.of(UUID.randomUUID()));

        assertThat(action(send)).containsEntry("restore_outcome", "LOCATED");
        assertThat(children())
                .extracting(FeedbackCopy::getState)
                .containsExactly(
                        FeedbackCopyState.PLANNED,
                        ownNote ? FeedbackCopyState.POSTED : FeedbackCopyState.WITHHELD,
                        FeedbackCopyState.PLANNED);
        assertThat(liveSends())
                .singleElement()
                .satisfies(id -> assertThat(action(id)).containsEntry("kind", "EDIT_FEEDBACK"));

        assertThat(context.getBean(RestoreCheckStore.class).lift()).isTrue();
        due();
        ActionTestSupport.record(context, claimSend(feedbackId), new ActionResult.Done(null));

        // The mark still stands, so the end of the edit takes the recorded note back.
        assertThat(liveSends())
                .singleElement()
                .satisfies(id ->
                        assertThat(action(id)).containsEntry("kind", ownNote ? "RETRACT_FEEDBACK" : "EDIT_FEEDBACK"));
    }

    /** The adoption keeps the found comment for the edit. The end of the edit takes it back instead. */
    @ParameterizedTest
    @CsvSource({"true,false,true", "false,true,true", "false,true,false", "true,true,false"})
    void shouldTakeBackAFoundCommentThatIsHeldBackBeforeItsEditStarts(boolean marked, boolean asked, boolean ownKey) {
        prepareSeparateSupport(negativeResult());
        findOnlyLaterComments(
                ownKey ? basis.findProblemIds(workspace.getId(), feedbackId) : List.of(UUID.randomUUID()));
        assertThat(context.getBean(RestoreCheckStore.class).lift()).isTrue();

        if (marked) mark(supportingResult.getId());
        if (asked) askToRemove(children().get(1));
        assertThat(children().get(1).getState()).isEqualTo(FeedbackCopyState.WITHHELD);
        due();
        ActionTestSupport.record(context, claimSend(feedbackId), new ActionResult.Done(null));

        assertThat(children())
                .extracting(FeedbackCopy::getState)
                .containsExactly(FeedbackCopyState.PLANNED, FeedbackCopyState.POSTED, FeedbackCopyState.PLANNED);
        assertThat(children().get(1).getExternalRef()).startsWith("ref-").endsWith("-line-1");
        assertThat(liveSends())
                .singleElement()
                .satisfies(id -> assertThat(action(id)).containsEntry("kind", "RETRACT_FEEDBACK"));
    }

    /** A mark is about the words of this feedback, and the key shows that the comment has other words. */
    @Test
    void shouldLeaveAFoundCommentWithAnotherKeyWhenOnlyAMarkHoldsItBack() {
        prepareSeparateSupport(negativeResult());
        findOnlyLaterComments(List.of(UUID.randomUUID()));
        assertThat(context.getBean(RestoreCheckStore.class).lift()).isTrue();
        mark(supportingResult.getId());
        due();

        ActionTestSupport.record(context, claimSend(feedbackId), new ActionResult.Done(null));

        assertThat(children().get(1).getState()).isEqualTo(FeedbackCopyState.WITHHELD);
        assertThat(liveSends())
                .allSatisfy(id -> assertThat(action(id).get("kind")).isNotEqualTo("RETRACT_FEEDBACK"));
    }

    /** Feedback that was never delivered ends as withheld or replaced here. The recorded comment makes it delivered. */
    @ParameterizedTest
    @EnumSource(
            value = ActionStopReason.class,
            names = {"WORKSPACE_INACTIVE", "EXPIRED", "RESTORE_HELD", "SUPERSEDED"})
    void shouldTakeBackAFoundCommentWhenItsEditEndsUnsent(ActionStopReason reason) {
        var other = negativeResult();
        prepareSeparateSupport(other);
        findOnlyLaterComments(basis.findProblemIds(workspace.getId(), feedbackId));
        assertThat(context.getBean(RestoreCheckStore.class).lift()).isTrue();
        due();
        var edit = claimSend(feedbackId);
        mark(supportingResult.getId());
        if (reason == ActionStopReason.SUPERSEDED) mark(other.getId());
        assertThat(current().getState())
                .isEqualTo(reason == ActionStopReason.SUPERSEDED ? FeedbackState.WITHHELD : FeedbackState.READY);

        ActionTestSupport.record(context, edit, new ActionResult.Cancelled(reason));

        assertThat(children().get(1).getState()).isEqualTo(FeedbackCopyState.POSTED);
        assertThat(current().getDeliveredAt()).isNotNull();
        assertThat(liveSends())
                .singleElement()
                .satisfies(id -> assertThat(action(id)).containsEntry("kind", "RETRACT_FEEDBACK"));
    }

    /** A lost edit left its own marker in the comment, so only the reference shows whose comment it is. */
    @Test
    void shouldLeaveAFoundCommentThatOtherFeedbackRecords() {
        prepareSeparateSupport(negativeResult());
        findOnlyLaterComments(basis.findProblemIds(workspace.getId(), feedbackId));
        assertThat(context.getBean(RestoreCheckStore.class).lift()).isTrue();
        String found = Objects.requireNonNull(children().get(1).getEditedRef());
        summary(onAnotherReview(FeedbackState.DELIVERED), FeedbackCopyState.POSTED, null, found);
        askToRemove(children().get(1));
        due();

        ActionTestSupport.record(context, claimSend(feedbackId), new ActionResult.Done(null));

        assertThat(children().get(1).getState()).isEqualTo(FeedbackCopyState.WITHHELD);
        assertThat(liveSends())
                .allSatisfy(id -> assertThat(action(id).get("kind")).isNotEqualTo("RETRACT_FEEDBACK"));
    }

    @Test
    void shouldDeleteTheCommentOnceWhenTwoReviewsOnlyObservedIt() {
        prepare(false);
        findOnlyLaterComments(basis.findProblemIds(workspace.getId(), feedbackId));
        assertThat(context.getBean(RestoreCheckStore.class).lift()).isTrue();
        var found = children().getFirst();
        var other = summary(onAnotherReview(FeedbackState.READY), FeedbackCopyState.PLANNED);
        copies.locate(
                other,
                Objects.requireNonNull(found.getEditedRef()),
                null,
                null,
                Objects.requireNonNull(found.getObservedMarker()),
                Objects.requireNonNull(found.getObservedKey()));

        askToRemoveCard();
        due();
        ActionTestSupport.record(context, claimSend(feedbackId), new ActionResult.Done(null));
        sendIfQueued();

        assertThat(provider.deleted).containsExactly(found.getId());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldIncludeAnAdoptedEditInRemovalUnlessItWasNotSent(boolean notSent) {
        prepare(false);
        long ws = workspace.getId();
        newSender().send(ws, feedbackId);
        var posted = children().getFirst();
        String ref = Objects.requireNonNull(posted.getExternalRef());
        var edit = summary(onAnotherReview(FeedbackState.READY), FeedbackCopyState.PLANNED);
        copies.locate(edit, ref, null, null, Objects.requireNonNull(posted.getWriteMarker()), "key");
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            assertThat(copies.beginWrite(ws, edit.getFeedbackId(), edit.getId(), Instant.now(), ref, null))
                    .isOne();
            if (notSent) {
                assertThat(copies.recordNotWritten(ws, edit.getFeedbackId(), edit.getId(), "Not sent"))
                        .isOne();
            }
        });

        askToRemoveCard();

        assertThat(children().getFirst().getRemovalAskedAt()).isNotNull();
        var after = copies.findByWorkspaceIdAndIdIn(ws, List.of(edit.getId())).getFirst();
        assertThat(after.getWriteStartedAt() == null).isEqualTo(notSent);
        assertThat(after.getRemovalAskedAt() == null).isEqualTo(notSent);
    }

    /** The mark is removed while nobody can read the work, so the waiting edit is withdrawn. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldRemoveAFoundCommentWhenItsWorkCanBeReadAgain(boolean askedWhileTheEditWaits) {
        prepare(true);
        findOnlyLaterComments(basis.findProblemIds(workspace.getId(), feedbackId));
        assertThat(context.getBean(RestoreCheckStore.class).lift()).isTrue();
        UUID markId = mark(supportingResult.getId());
        var note = children().get(1);
        if (askedWhileTheEditWaits) askToRemove(note);
        workIs(itemId, null);
        remove(markId);
        assertThat(current().getStopReason()).isEqualTo(FeedbackStopReason.ITEM_NOT_VISIBLE);
        assertThat(liveSends()).isEmpty();
        if (!askedWhileTheEditWaits) askToRemoveCard();

        workIs(itemId, TARGET);
        feedbackMarks.reconsider(workspace.getId(), feedbackId);
        for (int send = 0; send < 3; send++) sendIfQueued();

        assertThat(provider.deleted).contains(note.getId());
    }

    private void askToRemoveCard() {
        long ws = workspace.getId();
        var removal = context.getBean(CommentRemoval.class);
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            removal.lock(ws, feedbackId, developerId);
            removal.ask(ws, feedbackId, developerId);
        });
    }

    @Test
    void shouldDeleteOnlyTheFoundNoteOfThisFeedbackWhenTheEditEnds() {
        prepareSeparateSupport(negativeResult());
        findOnlyLaterComments(basis.findProblemIds(workspace.getId(), feedbackId));
        assertThat(context.getBean(RestoreCheckStore.class).lift()).isTrue();
        var left = children().get(1);
        var ours = children().get(2);
        summary(
                onAnotherReview(FeedbackState.DELIVERED),
                FeedbackCopyState.POSTED,
                null,
                Objects.requireNonNull(left.getEditedRef()));
        askToRemove(left);
        askToRemove(ours);
        due();
        ActionTestSupport.record(context, claimSend(feedbackId), new ActionResult.Done(null));

        due();
        newSender().send(workspace.getId(), feedbackId);

        assertThat(provider.deleted).containsExactly(ours.getId());
        assertThat(children().get(1).getWanted()).isEqualTo("PRESENT");
    }

    @Test
    void shouldLeaveTheFoundWordsOfAnotherPostWhenASecondMarkArrives() {
        var other = negativeResult();
        prepareSeparateSupport(other);
        findOnlyLaterComments(List.of(UUID.randomUUID()));
        assertThat(context.getBean(RestoreCheckStore.class).lift()).isTrue();
        mark(supportingResult.getId());
        endEditAndWithdrawItsFollowUp();

        mark(other.getId());
        sendIfQueued();

        assertThat(provider.deleted).isEmpty();
        assertThat(children()).extracting(FeedbackCopy::getWanted).containsOnly("PRESENT");
    }

    @Test
    void shouldLeaveTheWordsOfACommentThatOtherFeedbackRecords() {
        UUID ref = UUID.randomUUID();
        recordInOtherFeedback(ref);
        prepare(false);
        findEdited(List.of(ref));

        editTheFoundComments();

        assertThat(provider.physical).containsEntry(ref, EARLIER_WORDS);
        assertThat(provider.updates).isZero();
        assertThat(provider.summaryCreates).isZero();
        assertThat(current().getStopReason()).isEqualTo(FeedbackStopReason.PUBLIC_HISTORY_CHANGED);
        assertThat(children().getFirst().getStopReason()).isEqualTo(FeedbackStopReason.PUBLIC_HISTORY_CHANGED);
        assertThat(liveSends()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1})
    void shouldEditItsOwnFoundCommentBesideOneThatOtherFeedbackRecords(int recorded) {
        var refs = List.of(UUID.randomUUID(), UUID.randomUUID());
        recordInOtherFeedback(refs.get(recorded));
        prepare(true);
        findEdited(refs);

        editTheFoundComments();

        int own = 1 - recorded;
        assertThat(provider.physical)
                .containsOnly(
                        entry(refs.get(recorded), EARLIER_WORDS),
                        entry(
                                refs.get(own),
                                List.of("Add a focused regression test.", "Cover the failure case.")
                                        .get(own)));
        assertThat(children().get(recorded).getState()).isEqualTo(FeedbackCopyState.WITHHELD);
        assertThat(children().get(recorded).getStopReason()).isEqualTo(FeedbackStopReason.PUBLIC_HISTORY_CHANGED);
        assertThat(children().get(own).getState()).isEqualTo(FeedbackCopyState.POSTED);
        assertThat(current().getState()).isEqualTo(FeedbackState.DELIVERED);
        assertThat(liveSends()).isEmpty();
    }

    /** The composer knows this other feedback, so its record of the comment does not outdate what is prepared. */
    private void recordInOtherFeedback(UUID ref) {
        long ws = workspace.getId();
        summary(onAnotherReview(FeedbackState.DELIVERED), FeedbackCopyState.POSTED, null, ref.toString());
        jdbc.update(
                "UPDATE review SET checks = COALESCE(checks, '{}'::jsonb) || jsonb_build_object('feedbackComposition',"
                        + " jsonb_build_object(?::text, jsonb_build_object('publicationContext', ?::text)))"
                        + " WHERE id = ? AND workspace_id = ?",
                feedbackId.toString(),
                context.getBean(FeedbackPublicationContext.class).issue(ws, itemId, reviewId, List.of(developerId)),
                reviewId,
                ws);
    }

    /** The check finds one comment for each copy. A later edit gave the comments a key that no row stores. */
    private void findEdited(List<UUID> refs) {
        int later = Objects.requireNonNull(onTheWork(children().getFirst()).gen()) + 1;
        String key = DeliveryKeys.key(DeliveryKeys.Kind.WORK, workspace.getId(), "later edit");
        var found = new ArrayList<DeliveryMarkers.Marker>();
        for (var copy : children()) {
            UUID ref = refs.get(copy.getPosition());
            String part = WorkCopyDelivery.part(copy);
            // The check takes an anchored note only with its thread.
            String thread = copy.getPath() == null ? null : "discussion-" + part;
            provider.physical.put(ref, EARLIER_WORDS);
            provider.markers.put(ref, DeliveryKeys.workMarker(lane(TARGET), later, key, part));
            found.add(new DeliveryMarkers.Marker(
                    key, ref.toString(), thread, lane(TARGET), later, part, null, List.of(), false));
        }
        assertThat(action(findOnly(found))).containsEntry("restore_outcome", "LOCATED");
        assertThat(context.getBean(RestoreCheckStore.class).lift()).isTrue();
    }

    /** The second attempt reads back what the first one wrote. */
    private void editTheFoundComments() {
        for (int attempt = 0; attempt < 2 && !liveSends().isEmpty(); attempt++) {
            due();
            newSender(provider, mock(SilentModeQuery.class), markerEditor()).send(workspace.getId(), feedbackId);
        }
    }

    @Test
    void shouldLeaveAnotherFeedbacksCommentWhenRemovalFollowsTheEdit() {
        prepareSeparateSupport(negativeResult());
        findOnlyLaterComments(List.of(UUID.randomUUID()));
        assertThat(context.getBean(RestoreCheckStore.class).lift()).isTrue();
        var left = children().get(1);
        summary(
                onAnotherReview(FeedbackState.DELIVERED),
                FeedbackCopyState.POSTED,
                null,
                Objects.requireNonNull(left.getEditedRef()));
        mark(supportingResult.getId());
        endEditAndWithdrawItsFollowUp();

        askToRemoveCard();
        sendIfQueued();

        assertThat(provider.deleted)
                .doesNotContain(left.getId())
                .contains(children().getFirst().getId());
        assertThat(children().get(1).getWanted()).isEqualTo("PRESENT");
    }

    @Test
    void shouldLeaveAnotherFeedbacksCommentWhenAMarkArrivesWithoutASend() {
        prepareSeparateSupport(negativeResult());
        findOnlyLaterComments(basis.findProblemIds(workspace.getId(), feedbackId));
        assertThat(context.getBean(RestoreCheckStore.class).lift()).isTrue();
        var left = children().get(1);
        summary(
                onAnotherReview(FeedbackState.DELIVERED),
                FeedbackCopyState.POSTED,
                null,
                Objects.requireNonNull(left.getEditedRef()));
        withdrawWaitingEdit();

        mark(supportingResult.getId());
        sendIfQueued();

        assertThat(provider.deleted).isEmpty();
        assertThat(children().get(1).getWanted()).isEqualTo("PRESENT");
    }

    @Test
    void shouldCheckTheOwnerOfAFoundCommentAgainWhenAWithdrawalStarts() {
        prepareSeparateSupport(negativeResult());
        findOnlyLaterComments(basis.findProblemIds(workspace.getId(), feedbackId));
        assertThat(context.getBean(RestoreCheckStore.class).lift()).isTrue();
        withdrawWaitingEdit();
        withdraw();
        sendQueue.queue(current(), FeedbackSendAction.RETRACT, FeedbackSendState.PENDING);
        var left = children().get(1);
        assertThat(left.needsRemoval()).isTrue();
        summary(
                onAnotherReview(FeedbackState.DELIVERED),
                FeedbackCopyState.POSTED,
                null,
                Objects.requireNonNull(left.getEditedRef()));

        due();
        newSender().send(workspace.getId(), feedbackId);

        assertThat(provider.deleted)
                .doesNotContain(left.getId())
                .contains(children().getFirst().getId());
        assertThat(children().get(1).getWanted()).isEqualTo("PRESENT");
    }

    private void endEditAndWithdrawItsFollowUp() {
        due();
        ActionTestSupport.record(context, claimSend(feedbackId), new ActionResult.Done(null));
        withdrawWaitingEdit();
    }

    private void withdrawWaitingEdit() {
        sendQueue.queue(current(), FeedbackSendAction.EDIT, FeedbackSendState.DONE);
        assertThat(liveSends()).isEmpty();
    }

    private void sendIfQueued() {
        if (liveSends().isEmpty()) return;
        due();
        newSender().send(workspace.getId(), feedbackId);
    }

    /** The note was withheld before the first send, so it had no marker of its own when a later send posted it. */
    @Test
    void shouldFinishTheStartedNoteBesideANoteThatHadNoMarker() {
        mark(supportingResult.getId());
        prepareSeparateSupport(negativeResult());
        assertThat(children().get(1).getWriteMarker()).isNull();
        UUID send = leaveTheSendToItsCheck();
        var work = withALaterNote(basis.findProblemIds(workspace.getId(), feedbackId));
        // The read of the check misses the second note. The readback of the send finds it.
        markHistory(TARGET, work.subList(0, 2));

        settle(send, () -> {}).run();

        assertThat(action(send)).containsEntry("restore_outcome", "ABSENT");
        assertThat(children().get(1)).satisfies(note -> {
            assertThat(note.getState()).isEqualTo(FeedbackCopyState.POSTED);
            assertThat(onTheWork(note).key()).isEqualTo(work.get(1).key());
        });
        provider.physical.put(children().get(2).getId(), "note");
        liftAndSend();
        assertThat(children().get(2).getState()).isEqualTo(FeedbackCopyState.POSTED);
    }

    /** The rows of the newer feedback were lost in the restore. Its note still stands on the same lane. */
    @Test
    void shouldLeaveTheNoteOfNewerFeedbackAloneWhileTheMarkStands() {
        prepareSeparateSupport(negativeResult());
        mark(supportingResult.getId());
        UUID send = leaveTheSendToItsCheck();
        markHistory(TARGET, withALaterNote(List.of(UUID.randomUUID())));

        settle(send, () -> {}).run();

        assertThat(action(send)).containsEntry("restore_outcome", "FOUND");
        assertThat(children().get(1).getState()).isEqualTo(FeedbackCopyState.WITHHELD);
        assertThat(liveSends()).isEmpty();
    }

    private void askToRemove(FeedbackCopy copy) {
        new TransactionTemplate(transactionManager)
                .executeWithoutResult(
                        status -> context.getBean(CommentWishes.class).askRemoval(current(), List.of(copy.getId())));
    }

    /** Ends the check of the waiting send, which finds each comment from a later send about these problems. */
    private UUID findOnlyLaterComments(List<UUID> problemIds) {
        int later = Objects.requireNonNull(onTheWork(children().getFirst()).gen()) + 1;
        String key = new WorkCopyDelivery(workspace.getId(), TARGET, developerId)
                .key(FeedbackSendAction.POST, problemIds, later);
        return findOnly(children().stream()
                .map(copy -> marker(TARGET, key, later, WorkCopyDelivery.part(copy)))
                .toList());
    }

    /** Checks the send that waits against a work that holds only these comments. */
    private UUID findOnly(List<DeliveryMarkers.Marker> comments) {
        UUID send = liveSends().getFirst();
        barrier(false);
        markPending(send);
        markHistory(TARGET, comments);
        settle(send, markerReader, context.getBean(WorkCopyGenerations.class), () -> {})
                .run();
        return send;
    }

    /** Starts the writes of the planned copies and holds the send for its restore check, without an answer. */
    private UUID leaveTheSendToItsCheck() {
        var owner = claimSend(feedbackId);
        var copyIds = children().stream()
                .filter(copy -> copy.getState() == FeedbackCopyState.PLANNED)
                .map(FeedbackCopy::getId)
                .toList();
        assertThat(owner.fence()
                        .beginWrite(() -> transactions.fence(workspace.getId(), feedbackId, owner, copyIds, List.of())))
                .isTrue();
        ActionTestSupport.expireLease(jdbc, executionLane(feedbackId));
        barrier(false);
        markPending(owner.id());
        return owner.id();
    }

    /** The work as this send left it, with the held-back note from a later send about these problems. */
    private List<DeliveryMarkers.Marker> withALaterNote(List<UUID> problemIds) {
        var first = onTheWork(children().get(0));
        int later = Objects.requireNonNull(first.gen()) + 1;
        String key = new WorkCopyDelivery(workspace.getId(), TARGET, developerId)
                .key(FeedbackSendAction.POST, problemIds, later);
        return List.of(
                first,
                marker(TARGET, key, later, WorkCopyDelivery.part(children().get(1))),
                onTheWork(children().get(2)));
    }

    private DeliveryMarkers.Marker onTheWork(FeedbackCopy copy) {
        var written = DeliveryKeys.workMarkerOf(Objects.requireNonNull(copy.getWriteMarker()))
                .orElseThrow();
        return marker(TARGET, written.key(), Objects.requireNonNull(written.gen()), written.part());
    }

    private List<UUID> liveSends() {
        return jdbc.query(
                "SELECT id FROM agent_action WHERE workspace_id=? AND starts_with(idempotency_key, ?)"
                        + " AND ended_at IS NULL",
                (row, index) -> UUID.fromString(row.getString("id")),
                workspace.getId(),
                FeedbackSendQueue.ownerPrefix(feedbackId));
    }

    private void liftAndSend() {
        assertThat(context.getBean(RestoreCheckStore.class).lift()).isTrue();
        due();
        newSender().send(workspace.getId(), feedbackId);
    }
}
