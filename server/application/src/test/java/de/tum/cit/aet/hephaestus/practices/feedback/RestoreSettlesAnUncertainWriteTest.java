package de.tum.cit.aet.hephaestus.practices.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.core.action.ActionKind;
import de.tum.cit.aet.hephaestus.core.action.ActionRequest;
import de.tum.cit.aet.hephaestus.core.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.core.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.core.action.DeliveryMarkers;
import de.tum.cit.aet.hephaestus.core.action.RestoreCheckStore;
import de.tum.cit.aet.hephaestus.core.action.RestoreScope;
import de.tum.cit.aet.hephaestus.integration.core.spi.CopyDisposition;
import de.tum.cit.aet.hephaestus.integration.core.spi.CopyReceipt;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.LineNoteWriter;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackSendAction;
import java.time.Instant;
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
        var note = children().get(1);
        markHistory(TARGET, List.of(summary, laterNote(note)));

        settle(reconciling, () -> {}).run();

        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.POSTED);
        assertThat(copies.findById(note.getId()).orElseThrow()).satisfies(copy -> {
            assertThat(copy.getState()).isEqualTo(FeedbackCopyState.WRITE_STARTED);
            assertThat(copy.getExternalRef()).isNull();
        });
        assertThat(resolution(uncertain)).isNull();
    }

    @ParameterizedTest(name = "legacy lane receipt stored: {0}")
    @ValueSource(booleans = {false, true})
    void shouldReadBackTheOldNoteWhenAReconcilingSendHasNoProofForIt(boolean legacyReceipt) {
        prepare(true);
        long workspaceId = workspace.getId();
        var uncertain = leaveBothCopiesUncertain();
        var reconciling = reconcilingSend(uncertain);
        var summary = children().getFirst();
        var note = children().get(1);
        var summaryMarker = startedMarker(summary);
        var later = laterNote(note);
        markHistory(TARGET, List.of(summaryMarker, later));
        settle(reconciling, () -> {}).run();
        assertThat(action(reconciling)).containsEntry("restore_outcome", "ABSENT");

        if (legacyReceipt) {
            // Reproduce the receipt that a check could have stored from the later note before this fix.
            new TransactionTemplate(transactionManager)
                    .executeWithoutResult(status -> assertThat(copies.recoverPosted(
                                    workspaceId,
                                    feedbackId,
                                    note.getId(),
                                    later.nativeRef(),
                                    later.threadRef(),
                                    Instant.now()))
                            .isOne());
        }
        assertThat(context.getBean(RestoreCheckStore.class).lift()).isTrue();
        var writer = mock(LineNoteWriter.class);
        when(writer.kind()).thenReturn(IntegrationKind.GITHUB);
        when(writer.findPosted(eq(target), any()))
                .thenReturn(List.of(new CopyReceipt(
                        summary.getId(),
                        CopyDisposition.PRESERVED_EXISTING,
                        summaryMarker.nativeRef(),
                        null,
                        true,
                        null)));

        due();
        newSender(writer).send(workspaceId, feedbackId);

        verify(writer)
                .findPosted(
                        eq(target),
                        argThat(publication -> publication.notes().size() == 1
                                && publication.notes().getFirst().copyId().equals(note.getId())
                                && publication.notes().getFirst().writeMarker().equals(note.getWriteMarker())));
        verify(writer, never()).postPackage(any(), any(), any());
        assertThat(resolution(uncertain)).isNull();
    }

    private DeliveryMarkers.Marker laterNote(FeedbackCopy note) {
        // The newer feedback's rows were lost in the restore. Its note still exists on the same lane.
        var original = startedMarker(note);
        int generation = Objects.requireNonNull(original.gen()) + 1;
        var newerKey = deliveryKey(TARGET, FeedbackSendAction.POST, generation);
        return marker(TARGET, newerKey, generation, Objects.requireNonNull(original.part()));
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
