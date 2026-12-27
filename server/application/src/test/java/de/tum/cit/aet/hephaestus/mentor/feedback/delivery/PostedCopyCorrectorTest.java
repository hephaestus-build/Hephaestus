package de.tum.cit.aet.hephaestus.mentor.feedback.delivery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.delivery.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.delivery.action.ActionKind;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyUpdateKind;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyUpdateReceipt;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackTarget;
import de.tum.cit.aet.hephaestus.delivery.spi.SummaryContent;
import de.tum.cit.aet.hephaestus.delivery.spi.SummaryHandle;
import de.tum.cit.aet.hephaestus.delivery.spi.SummaryWriter;
import de.tum.cit.aet.hephaestus.mentor.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopy;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopyReadback;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopyRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackVisibilityService;
import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.CopyCorrectionTransactions.CorrectionAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.testconfig.FeedbackTestMarkers;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.node.JsonNodeFactory;

@Tag("unit")
class PostedCopyCorrectorTest {
    static final ActionAttempt OWNER = new ActionAttempt(
            UUID.randomUUID(),
            1L,
            ActionKind.WORK_COMMENT,
            "feedback:" + UUID.randomUUID() + ":1:RETRACT",
            "v0:key",
            JsonNodeFactory.instance.objectNode(),
            1,
            1,
            false,
            false,
            null,
            proof -> proof.getAsBoolean(),
            null);

    @Test
    void shouldNotEnterTheWriteFenceForACommentKnownToBeGone() {
        var copy = mock(FeedbackCopy.class);
        when(copy.deletedOnWork()).thenReturn(true);
        when(copy.getState()).thenReturn(FeedbackCopyState.POSTED);
        var repository = mock(FeedbackCopyRepository.class);
        var transactions = mock(CopyCorrectionTransactions.class);
        var feedback = Feedback.builder()
                .id(UUID.randomUUID())
                .workspaceId(1)
                .developerId(2)
                .build();
        new PostedCopyCorrector(
                        repository,
                        mock(FeedbackVisibilityService.class),
                        List.of(),
                        List.of(),
                        transactions,
                        FeedbackTargetResolverMocks.unmoved())
                .correct(
                        new FeedbackSendTransactions.Attempt(feedback, FeedbackSendAction.RETRACT, List.of(copy), 1),
                        mock(FeedbackTarget.class),
                        OWNER);
        verifyNoInteractions(repository, transactions);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldRemoveAPostedOrUnconfirmedRestoredSummary(boolean unconfirmed) {
        var visibility = mock(FeedbackVisibilityService.class);
        var writer = mock(SummaryWriter.class);
        var transactions = mock(CopyCorrectionTransactions.class);
        var target = mock(FeedbackTarget.class);
        var integration = mock(WorkspaceConnectionRef.class);
        when(target.integration()).thenReturn(integration);
        when(integration.kind()).thenReturn(IntegrationKind.GITLAB);
        when(writer.kind()).thenReturn(IntegrationKind.GITLAB);
        UUID id = UUID.randomUUID(), copyId = UUID.randomUUID();
        var feedback = Feedback.builder()
                .id(id)
                .workspaceId(1)
                .developerId(2)
                .body("Original guidance.")
                .build();
        var copy = FeedbackCopy.builder()
                .id(copyId)
                .feedbackId(id)
                .workspaceId(1)
                .kind(FeedbackCopyKind.SUMMARY)
                .state(unconfirmed ? FeedbackCopyState.RETRACTED : FeedbackCopyState.POSTED)
                .readback(unconfirmed ? FeedbackCopyReadback.TRANSIENT : null)
                .stopReason(unconfirmed ? FeedbackStopReason.NO_AI : null)
                .externalRef("note-17")
                .writeKey(copyId.toString())
                .writeMarker(FeedbackTestMarkers.copyMarker(copyId))
                .build();
        var repository = mock(FeedbackCopyRepository.class);
        when(repository.incorrectCopyIds(1, id)).thenReturn(Set.of(copyId));
        when(transactions.admitCorrection(1, id, OWNER, copyId, false)).thenReturn(CorrectionAdmission.ADMITTED);
        when(writer.updateSummary(eq(target), any(), any()))
                .thenReturn(new CopyUpdateReceipt(copyId, CopyUpdateKind.EDITED, "note-17", null, null));
        new PostedCopyCorrector(
                        repository,
                        visibility,
                        List.of(writer),
                        List.of(),
                        transactions,
                        FeedbackTargetResolverMocks.unmoved())
                .correct(
                        new FeedbackSendTransactions.Attempt(feedback, FeedbackSendAction.RETRACT, List.of(copy), 1),
                        target,
                        OWNER);
        var content = ArgumentCaptor.forClass(SummaryContent.class);
        verify(writer).updateSummary(eq(target), eq(new SummaryHandle("note-17", null)), content.capture());
        assertThat(content.getValue().writeMarker()).isEqualTo(copy.getWriteMarker());
        assertThat(content.getValue().body()).doesNotContain("Original guidance.");
        verify(transactions).correction(1, id, OWNER, copyId, FeedbackCopyState.RETRACTED.name());
        assertThat(copy.getBody()).isNull();
        assertThat(feedback.getBody()).isEqualTo("Original guidance.");
    }

    /**
     * Each restore is admitted inside the action's write fence, after the fence's waits, and once per copy: a narrowing
     * that commits while the first restore is on the provider refuses the second.
     */
    @Test
    void shouldCheckEachRestoreInsideTheWriteFenceAfterItsWaits() {
        var visibility = mock(FeedbackVisibilityService.class);
        var writer = mock(SummaryWriter.class);
        var tx = mock(CopyCorrectionTransactions.class);
        var target = mock(FeedbackTarget.class);
        var integration = mock(WorkspaceConnectionRef.class);
        when(target.integration()).thenReturn(integration);
        when(integration.kind()).thenReturn(IntegrationKind.GITLAB);
        when(writer.kind()).thenReturn(IntegrationKind.GITLAB);
        UUID id = UUID.randomUUID(), first = UUID.randomUUID(), second = UUID.randomUUID();
        var parent = Feedback.builder()
                .id(id)
                .workspaceId(1)
                .developerId(2)
                .body("Guidance.")
                .build();
        var inFence = new AtomicBoolean();
        var owner = new ActionAttempt(
                OWNER.id(),
                1L,
                ActionKind.WORK_COMMENT,
                OWNER.idempotencyKey(),
                "v0:key",
                JsonNodeFactory.instance.objectNode(),
                1,
                1,
                false,
                false,
                null,
                proof -> {
                    inFence.set(true);
                    try {
                        return proof.getAsBoolean();
                    } finally {
                        inFence.set(false);
                    }
                },
                null);
        when(tx.admitCorrection(1, id, owner, first, true)).thenAnswer(call -> {
            assertThat(inFence).isTrue();
            return CorrectionAdmission.ADMITTED;
        });
        when(tx.admitCorrection(1, id, owner, second, true)).thenAnswer(call -> {
            assertThat(inFence).isTrue();
            return CorrectionAdmission.SKIPPED;
        });
        when(writer.updateSummary(eq(target), any(), any()))
                .thenReturn(new CopyUpdateReceipt(first, CopyUpdateKind.EDITED, "note-1", null, null));
        new PostedCopyCorrector(
                        mock(FeedbackCopyRepository.class),
                        visibility,
                        List.of(writer),
                        List.of(),
                        tx,
                        FeedbackTargetResolverMocks.unmoved())
                .correct(
                        new FeedbackSendTransactions.Attempt(
                                parent,
                                FeedbackSendAction.RETRACT,
                                List.of(retracted(id, first, 0, "note-1"), retracted(id, second, 1, "note-2")),
                                1),
                        target,
                        owner);
        verify(tx).admitCorrection(1, id, owner, first, true);
        verify(tx).admitCorrection(1, id, owner, second, true);
        verify(writer, times(1)).updateSummary(eq(target), any(), any());
        verify(writer).updateSummary(eq(target), eq(new SummaryHandle("note-1", null)), any());
    }

    @Test
    void shouldCorrectEachCopyAtThePlaceThatWorkKnowsThen() {
        var writer = mock(SummaryWriter.class);
        var tx = mock(CopyCorrectionTransactions.class);
        var target = mock(FeedbackTarget.class);
        var renamed = mock(FeedbackTarget.class);
        var integration = mock(WorkspaceConnectionRef.class);
        when(target.integration()).thenReturn(integration);
        when(renamed.integration()).thenReturn(integration);
        when(integration.kind()).thenReturn(IntegrationKind.GITLAB);
        when(writer.kind()).thenReturn(IntegrationKind.GITLAB);
        var targets = FeedbackTargetResolverMocks.unmoved();
        when(targets.current(target)).thenReturn(target, renamed);
        UUID id = UUID.randomUUID(), first = UUID.randomUUID(), second = UUID.randomUUID();
        when(tx.admitCorrection(eq(1L), eq(id), eq(OWNER), any(), eq(true))).thenReturn(CorrectionAdmission.ADMITTED);
        var places = new HashMap<SummaryHandle, FeedbackTarget>();
        when(writer.updateSummary(any(), any(), any())).thenAnswer(call -> {
            SummaryHandle note = call.getArgument(1);
            places.put(note, call.getArgument(0));
            SummaryContent content = call.getArgument(2);
            return new CopyUpdateReceipt(content.copyId(), CopyUpdateKind.EDITED, note.externalRef(), null, null);
        });

        new PostedCopyCorrector(
                        mock(FeedbackCopyRepository.class),
                        mock(FeedbackVisibilityService.class),
                        List.of(writer),
                        List.of(),
                        tx,
                        targets)
                .correct(
                        new FeedbackSendTransactions.Attempt(
                                Feedback.builder()
                                        .id(id)
                                        .workspaceId(1)
                                        .body("Guidance.")
                                        .build(),
                                FeedbackSendAction.RETRACT,
                                List.of(retracted(id, first, 0, "note-1"), retracted(id, second, 1, "note-2")),
                                1),
                        target,
                        OWNER);

        assertThat(places)
                .containsOnly(
                        entry(new SummaryHandle("note-1", null), target),
                        entry(new SummaryHandle("note-2", null), renamed));
    }

    @Test
    void shouldAdmitNoCorrectionWhenTheActionRefusesItsWrite() {
        var writer = mock(SummaryWriter.class);
        var tx = mock(CopyCorrectionTransactions.class);
        UUID id = UUID.randomUUID(), copyId = UUID.randomUUID();
        var owner = new ActionAttempt(
                OWNER.id(),
                1L,
                ActionKind.WORK_COMMENT,
                OWNER.idempotencyKey(),
                "v0:key",
                JsonNodeFactory.instance.objectNode(),
                1,
                1,
                false,
                false,
                null,
                proof -> false,
                null);
        new PostedCopyCorrector(
                        mock(FeedbackCopyRepository.class),
                        mock(FeedbackVisibilityService.class),
                        List.of(writer),
                        List.of(),
                        tx,
                        FeedbackTargetResolverMocks.unmoved())
                .correct(
                        new FeedbackSendTransactions.Attempt(
                                Feedback.builder().id(id).workspaceId(1).build(),
                                FeedbackSendAction.RETRACT,
                                List.of(retracted(id, copyId, 0, "note-1")),
                                1),
                        mock(FeedbackTarget.class),
                        owner);
        verify(tx, never()).admitCorrection(anyLong(), any(), any(), any(), anyBoolean());
        verify(writer, never()).updateSummary(any(), any(), any());
    }

    private static FeedbackCopy retracted(UUID feedbackId, UUID copyId, int position, String ref) {
        return FeedbackCopy.builder()
                .id(copyId)
                .feedbackId(feedbackId)
                .workspaceId(1)
                .position(position)
                .kind(FeedbackCopyKind.SUMMARY)
                .state(FeedbackCopyState.RETRACTED)
                .externalRef(ref)
                .writeKey(copyId.toString())
                .writeMarker(FeedbackTestMarkers.copyMarker(copyId))
                .build();
    }

    @Test
    void shouldSkipAPreviouslyRefusedRestoreWhenAnotherCopyNeedsCorrection() {
        var visibility = mock(FeedbackVisibilityService.class);
        var writer = mock(SummaryWriter.class);
        var tx = mock(CopyCorrectionTransactions.class);
        UUID id = UUID.randomUUID();
        var parent = Feedback.builder().id(id).workspaceId(1).build();
        new PostedCopyCorrector(
                        mock(FeedbackCopyRepository.class),
                        visibility,
                        List.of(writer),
                        List.of(),
                        tx,
                        FeedbackTargetResolverMocks.unmoved())
                .correct(
                        new FeedbackSendTransactions.Attempt(
                                parent,
                                FeedbackSendAction.RETRACT,
                                List.of(FeedbackCopy.builder()
                                        .kind(FeedbackCopyKind.SUMMARY)
                                        .state(FeedbackCopyState.RETRACTED)
                                        .stopReason(FeedbackStopReason.NO_AI)
                                        .externalRef("1")
                                        .build()),
                                1),
                        mock(FeedbackTarget.class),
                        OWNER);
        verify(tx, never()).admitCorrection(anyLong(), any(), any(), any(), anyBoolean());
        verify(writer, never()).updateSummary(any(), any(), any());
    }
}
