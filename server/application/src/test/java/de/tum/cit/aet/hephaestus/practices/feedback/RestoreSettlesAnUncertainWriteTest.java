package de.tum.cit.aet.hephaestus.practices.feedback;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.core.action.ActionKind;
import de.tum.cit.aet.hephaestus.core.action.ActionRequest;
import de.tum.cit.aet.hephaestus.core.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.core.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.core.action.DeliveryMarkers;
import de.tum.cit.aet.hephaestus.core.action.RestoreCheckStore;
import de.tum.cit.aet.hephaestus.core.action.RestoreScope;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackCopyState;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A send that reconciles an uncertain write can end in its restore check. The copies that check recovers must then
 * resolve that write, or the uncertain write blocks its work-target lane for every later copy on that work.
 */
class RestoreSettlesAnUncertainWriteTest extends AbstractFeedbackRestoreIntegrationTest {
    private static final String TARGET = "github:123#31";

    @ParameterizedTest(name = "every copy found: {0}")
    @ValueSource(booleans = {true, false})
    void shouldResolveTheUncertainWriteOnlyWhenEveryStartedCopyIsRecovered(boolean everyCopyFound) {
        prepare(true);
        var uncertain = leaveBothCopiesUncertain();
        String lane = (String) Objects.requireNonNull(action(uncertain).get("lane_key"));
        assertThat(lane).isEqualTo("work-target:" + workspace.getId() + ":" + TARGET);
        assertThat(action(uncertain)).containsEntry("state", "UNCERTAIN");
        var reconciling = reconcilingSend(uncertain);
        var summary = startedMarker(children().getFirst());
        var note = startedMarker(children().get(1));
        markHistory(TARGET, everyCopyFound ? List.of(summary, note) : List.of(summary));

        settle(reconciling, () -> {}).run();

        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.POSTED);
        if (!everyCopyFound) {
            // The note may still be on the work: the reconciling send reads it back and decides.
            assertThat(children().get(1).getState()).isEqualTo(FeedbackCopyState.WRITE_STARTED);
            assertThat(resolution(uncertain)).isNull();
            return;
        }
        assertThat(children().get(1).getState()).isEqualTo(FeedbackCopyState.POSTED);
        assertThat(resolution(uncertain)).isEqualTo("FOUND");
        assertThat(context.getBean(RestoreCheckStore.class).lift()).isTrue();
        var later = new TransactionTemplate(transactionManager)
                .execute(status -> actions.enqueue(ActionRequest.keyedByIdempotency(
                        ActionKind.DELIVER_FEEDBACK,
                        workspace.getId(),
                        lane,
                        FeedbackSendQueue.lane(feedbackId) + ":later:POST",
                        mapper.createObjectNode().put("feedbackId", feedbackId.toString()),
                        new ActionRequest.Options(developerId, 8, null, null, new RestoreScope.Target(TARGET, AT)))));
        assertThat(ActionTestSupport.claimLane(jdbc, mapper, lane, context))
                .hasValueSatisfying(attempt -> assertThat(attempt.id()).isEqualTo(later));
    }

    @Test
    void shouldLeaveTheUncertainWriteUnresolvedWhenOnlyTheLaneMatchesTheLostNote() {
        prepare(true);
        var uncertain = leaveBothCopiesUncertain();
        var reconciling = reconcilingSend(uncertain);
        var summary = startedMarker(children().getFirst());
        var note = startedMarker(children().get(1));
        // A later feedback's note in the same copy lane, whose rows the restore lost: its key is unknown here.
        var laterNote = marker(
                TARGET, "later-key", Objects.requireNonNull(note.gen()) + 1, Objects.requireNonNull(note.part()));
        markHistory(TARGET, List.of(summary, laterNote));

        settle(reconciling, () -> {}).run();

        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.POSTED);
        assertThat(resolution(uncertain)).isNull();
    }

    /** Holds the restore barrier, rechecks the feedback, and returns the send that reconciles {@code uncertain}. */
    private UUID reconcilingSend(UUID uncertain) {
        barrier(false);
        store.recheck(workspace.getId(), feedbackId, developerId);
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM agent_action WHERE workspace_id=? AND payload->>'reconciles'=?",
                UUID.class,
                workspace.getId(),
                uncertain.toString()));
    }

    /** Starts both copies and ends the send on its last attempt without a receipt, so its write stays uncertain. */
    private UUID leaveBothCopiesUncertain() {
        var owner = claimSend(feedbackId);
        var copyIds = children().stream().map(FeedbackCopy::getId).toList();
        assertThat(owner.fence()
                        .beginWrite(() -> transactions.fence(workspace.getId(), feedbackId, owner, copyIds, List.of())))
                .isTrue();
        finishSend(feedbackId, owner, true);
        return owner.id();
    }

    /** The marker that the copy's started write left on the work. */
    private DeliveryMarkers.Marker startedMarker(FeedbackCopy copy) {
        var written = DeliveryKeys.workMarkerOf(Objects.requireNonNull(copy.getWriteMarker()))
                .orElseThrow();
        return marker(TARGET, written.key(), Objects.requireNonNull(written.gen()), written.part());
    }

    private @Nullable String resolution(UUID actionId) {
        return jdbc.queryForObject(
                "SELECT uncertainty_resolution FROM agent_action WHERE id = ?", String.class, actionId);
    }
}
