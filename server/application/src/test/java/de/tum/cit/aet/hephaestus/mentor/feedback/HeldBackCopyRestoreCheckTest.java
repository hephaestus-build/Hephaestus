package de.tum.cit.aet.hephaestus.mentor.feedback;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.delivery.action.ActionResult;
import de.tum.cit.aet.hephaestus.delivery.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.delivery.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.delivery.action.DeliveryMarkers;
import de.tum.cit.aet.hephaestus.delivery.action.RestoreCheckStore;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.delivery.spi.WorkCopyGenerations;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A mark or a removal request holds back a copy that a send after the recovery point can have posted. A mark that is
 * removed while the check is pending changes no copy. The end of the check does.
 */
class HeldBackCopyRestoreCheckTest extends AbstractFeedbackRestoreIntegrationTest {
    private static final String TARGET = "github:123#31";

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
        UUID note = children().get(1).getId();
        new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> copies.askRemoval(workspace.getId(), feedbackId, List.of(note)));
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
        UUID send = liveSends().getFirst();
        barrier(false);
        markPending(send);
        int later = Objects.requireNonNull(onTheWork(children().getFirst()).gen()) + 1;
        String key = new WorkCopyDelivery(workspace.getId(), TARGET, developerId)
                .key(
                        FeedbackSendAction.POST,
                        ownNote ? basis.findProblemIds(workspace.getId(), feedbackId) : List.of(UUID.randomUUID()),
                        later);
        markHistory(
                TARGET,
                children().stream()
                        .map(copy -> marker(TARGET, key, later, WorkCopyDelivery.part(copy)))
                        .toList());

        settle(send, markerReader, context.getBean(WorkCopyGenerations.class), () -> {})
                .run();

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
