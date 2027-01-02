package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.context.commands.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.context.commands.action.DeliveryMarkers;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.context.commands.spi.WorkCopyGenerations;
import de.tum.cit.aet.hephaestus.mentoring.privacy.adapter.PracticesPersonDataCatalog;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

class RestoreTwoGenerationsTest extends AbstractFeedbackRestoreIntegrationTest {
    @Autowired
    private WorkCopyGenerations workCopies;

    @Autowired
    private PracticesPersonDataCatalog data;

    @ParameterizedTest(name = "row {0}: {1}")
    @CsvSource({"67,github:42#8", "68,gitlab:42!8", "68,gitlab:42#8"})
    void shouldAdvancePastBothPostedGenerations(int row, String target) {
        boolean anchored = target.contains("!");
        keepCopiesWithoutTheirOriginalSend(target, anchored);
        barrier(true);
        var id = enqueue(target, 1, "new-key");
        // Not the key of the first post: the prepared copy has that key, so the check would find the copy itself.
        var first = marker(target, "lost", 1, "summary");
        String secondKey = deliveryKey(target, FeedbackSendAction.EDIT, 2);
        var second = marker(target, secondKey, 2, "summary");
        var note = marker(target, secondKey, 2, "line-1");
        markHistory(target, anchored ? List.of(first, second, note) : List.of(first, second));

        settle(id, () -> {}).run();

        assertThat(row).isIn(67, 68);
        assertThat(observedFloors).containsEntry(lane(target), 2);
        assertThat(floors).containsEntry(lane(target), 2);
        var adoptedSummary =
                new WorkCopyGenerations.FoundPart("summary", second.nativeRef(), null, second.key(), 2, null);
        var adoptedNote =
                new WorkCopyGenerations.FoundPart("line-1", note.nativeRef(), note.threadRef(), note.key(), 2, null);
        assertThat(adoptions)
                .containsExactly(anchored ? List.of(adoptedNote, adoptedSummary) : List.of(adoptedSummary));
        assertThat(action(id)).containsEntry("state", "CANCELLED").containsEntry("restore_outcome", "LOCATED");
        assertThat(jdbc.queryForList(
                        "SELECT idempotency_key FROM agent_action WHERE workspace_id=? AND lane_key=? AND"
                                + " operation='EDIT'",
                        String.class,
                        workspace.getId(),
                        FeedbackSendQueue.lane(feedbackId)))
                .isEmpty();
        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.PLANNED);
        assertThat(provider.summaryCreates).isZero();
        assertRead(target);
    }

    @ParameterizedTest(name = "row 69: started={0}")
    @ValueSource(booleans = {false, true})
    void shouldSupersedeTheUnstartedCopyAndLeaveTheStartedCopyForReadback(boolean started) {
        String target = "github:42#8";
        keepCopiesWithoutTheirOriginalSend(target, false);
        var id = enqueueBeforeBarrier(target, started, "earlier");
        barrier(true);
        markPending(id);
        var existing = marker(target, "later", 2, "summary");
        markHistory(target, List.of(existing));

        settle(id, () -> {}).run();

        assertThat(action(id)).containsEntry("state", started ? "EXECUTING" : "CANCELLED");
        assertThat(jdbc.queryForList(
                        "SELECT id FROM agent_action WHERE workspace_id=? AND lane_key=? AND" + " operation='EDIT'",
                        UUID.class,
                        workspace.getId(),
                        FeedbackSendQueue.lane(feedbackId)))
                .isEmpty();
        assertThat(adoptions)
                .containsExactly(List.of(new WorkCopyGenerations.FoundPart(
                        "summary", existing.nativeRef(), existing.threadRef(), existing.key(), 2, null)));
        assertThat(provider.summaryCreates).isZero();
    }

    @ParameterizedTest(name = "row {0}: {1}")
    @CsvSource({"69a,github:42#8,true", "75,gitlab:42!8,true", "75,gitlab:42#8,false"})
    void shouldCheckTheFirstCopyForAWorkItemWithoutALiveAction(String row, String target, boolean lifted) {
        keepCopiesWithoutTheirOriginalSend(target, false);
        var lost = marker(target, "lost", 2, "summary");
        markHistory(target, List.of(lost));
        var approved = enqueueAtBarrier(target, "regenerated", lifted);

        settle(approved, () -> {}).run();

        assertThat(row).isIn("69a", "75");
        assertThat(reads).containsExactly(target);
        assertThat(adoptions)
                .containsExactly(List.of(new WorkCopyGenerations.FoundPart(
                        "summary", lost.nativeRef(), lost.threadRef(), lost.key(), 2, null)));
        assertThat(action(approved)).containsEntry("state", "CANCELLED");
        assertRead(target);
    }

    @Test
    void shouldDiscardACompleteReadWhenItsCheckTokenMovesOn() {
        String target = "github:42#8";
        keepCopiesWithoutTheirOriginalSend(target, false);
        barrier(true);
        var id = enqueue(target, 1, "new-key");
        markHistory(target, List.of(marker(target, "lost", 2, "summary")));
        var stale = settle(id, () -> {});
        var current = settle(id, () -> {});

        stale.run();

        assertThat(floors).isEmpty();
        assertThat(adoptions).isEmpty();
        assertThat(jdbc.queryForList(
                        "SELECT provider_target FROM restore_target_read WHERE workspace_id=? AND"
                                + " provider_target=?",
                        String.class,
                        workspace.getId(),
                        target))
                .isEmpty();
        current.run();
        assertRead(target);
    }

    @Test
    void theFirstCopyAfterRestoreUsesAGenerationAboveBothProviderMarkers() {
        long workspaceId = workspace.getId();
        var source = new WorkCopyDelivery(workspaceId, "github:123#31", developerId);
        workCopies.raiseFloor(workspaceId, developerId, source.lane(), 2);
        workCopies.raiseFloor(workspaceId, developerId, source.lane(), 1);

        prepare(false);

        var marker = DeliveryKeys.workMarkerOf(
                        Objects.requireNonNull(children().getFirst().getWriteMarker()))
                .orElseThrow();
        assertThat(marker.gen()).isEqualTo(3);
        var problems = basis.findProblemIds(workspaceId, feedbackId);
        assertThat(marker.key())
                .isNotIn(
                        source.key(FeedbackSendAction.POST, problems, 1),
                        source.key(FeedbackSendAction.POST, problems, 2));
    }

    @Test
    void refusesAFloorThatLeavesNoLaterGeneration() {
        long workspaceId = workspace.getId();
        var source = new WorkCopyDelivery(workspaceId, "github:123#31", developerId);
        assertThatThrownBy(() -> workCopies.raiseFloor(workspaceId, developerId, source.lane(), Integer.MAX_VALUE))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aGenerationTwoProviderDraftRaisesTheFloorToTwo() {
        long workspaceId = workspace.getId();
        var source = new WorkCopyDelivery(workspaceId, "github:123#31", developerId);
        var draft = new DeliveryMarkers.Marker(
                source.key(FeedbackSendAction.POST, List.of(), 2),
                "pending-review",
                null,
                source.lane(),
                2,
                "summary",
                null,
                List.of(),
                true);
        var read = new DeliveryMarkers.Complete(List.of(draft));

        for (var marker : read.markers()) {
            workCopies.raiseFloor(
                    workspaceId,
                    developerId,
                    Objects.requireNonNull(marker.lane()),
                    Objects.requireNonNull(marker.gen()));
        }

        assertThat(jdbc.queryForObject("""
                SELECT last_generation FROM work_copy_generation WHERE workspace_id = ? AND copy_lane = ?
                """, Integer.class, workspaceId, source.lane()))
                .isEqualTo(2);
        prepare(false);
        var posted = DeliveryKeys.workMarkerOf(
                        Objects.requireNonNull(children().getFirst().getWriteMarker()))
                .orElseThrow();
        assertThat(posted.gen()).isEqualTo(3);
    }

    @Test
    void accountPurgeRemovesAFloorWithNoFeedbackOrAction() {
        long workspaceId = workspace.getId();
        var source = new WorkCopyDelivery(workspaceId, "github:123#31", developerId);
        workCopies.raiseFloor(workspaceId, developerId, source.lane(), 2);

        // As the purge of an account calls it, in its transaction.
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> data.eraseAccount(developerId));

        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM work_copy_generation WHERE workspace_id = ? AND copy_lane = ?",
                        Long.class,
                        workspaceId,
                        source.lane()))
                .isZero();
    }
}
