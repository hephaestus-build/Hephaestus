package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.delivery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.context.commands.spi.CommentTarget;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyUpdateKind;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyUpdateReceipt;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.context.commands.spi.SummaryComment;
import de.tum.cit.aet.hephaestus.context.commands.spi.SummaryCommentWriter;
import de.tum.cit.aet.hephaestus.context.commands.spi.SummaryReceipt;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackCopy;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackCopyReadback;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackCopyRepository;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackVisibilityService;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.delivery.CopyCorrectionTransactions.CorrectionAdmission;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.testconfig.FeedbackTestMarkers;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;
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
            FeedbackSendAdapter.KIND,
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

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldRemoveAPostedOrUnconfirmedRestoredSummary(boolean unconfirmed) {
        var visibility = mock(FeedbackVisibilityService.class);
        var writer = mock(SummaryCommentWriter.class);
        var transactions = mock(CopyCorrectionTransactions.class);
        var target = mock(CommentTarget.class);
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
        var gone = mock(FeedbackCopy.class);
        var goneId = UUID.randomUUID();
        when(gone.getId()).thenReturn(goneId);
        when(gone.deletedOnWork()).thenReturn(true);
        when(gone.getState()).thenReturn(FeedbackCopyState.POSTED);
        var repository = mock(FeedbackCopyRepository.class);
        when(repository.incorrectCopyIds(1, id)).thenReturn(Set.of(goneId, copyId));
        when(transactions.admitCorrection(1, id, OWNER, copyId)).thenReturn(CorrectionAdmission.ADMITTED);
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
                        new FeedbackSendTransactions.Attempt(
                                feedback, FeedbackSendAction.RETRACT, List.of(gone, copy), 1),
                        target,
                        OWNER);
        verify(transactions, never()).admitCorrection(1, id, OWNER, goneId);
        var content = ArgumentCaptor.forClass(SummaryComment.class);
        verify(writer).updateSummary(eq(target), eq(new SummaryReceipt("note-17", null)), content.capture());
        assertThat(content.getValue().writeMarker()).isEqualTo(copy.getWriteMarker());
        assertThat(content.getValue().body()).doesNotContain("Original guidance.");
        verify(transactions).correction(1, id, OWNER, copyId, FeedbackCopyState.RETRACTED.name());
        assertThat(copy.getBody()).isNull();
        assertThat(feedback.getBody()).isEqualTo("Original guidance.");
    }

    @Test
    void shouldCorrectEachCopyAtThePlaceThatWorkKnowsThen() {
        var writer = mock(SummaryCommentWriter.class);
        var tx = mock(CopyCorrectionTransactions.class);
        var target = mock(CommentTarget.class);
        var renamed = mock(CommentTarget.class);
        var integration = mock(WorkspaceConnectionRef.class);
        when(target.integration()).thenReturn(integration);
        when(renamed.integration()).thenReturn(integration);
        when(integration.kind()).thenReturn(IntegrationKind.GITLAB);
        when(writer.kind()).thenReturn(IntegrationKind.GITLAB);
        var targets = FeedbackTargetResolverMocks.unmoved();
        when(targets.current(target)).thenReturn(target, renamed);
        UUID id = UUID.randomUUID(), first = UUID.randomUUID(), second = UUID.randomUUID();
        when(tx.admitCorrection(eq(1L), eq(id), eq(OWNER), any())).thenReturn(CorrectionAdmission.ADMITTED);
        var places = new HashMap<SummaryReceipt, CommentTarget>();
        when(writer.updateSummary(any(), any(), any())).thenAnswer(call -> {
            SummaryReceipt note = call.getArgument(1);
            places.put(note, call.getArgument(0));
            SummaryComment content = call.getArgument(2);
            return new CopyUpdateReceipt(content.copyId(), CopyUpdateKind.EDITED, note.externalRef(), null, null);
        });

        var visibility = mock(FeedbackVisibilityService.class);
        when(visibility.withdrawn(1, id)).thenReturn(true);
        new PostedCopyCorrector(mock(FeedbackCopyRepository.class), visibility, List.of(writer), List.of(), tx, targets)
                .correct(
                        new FeedbackSendTransactions.Attempt(
                                Feedback.builder()
                                        .id(id)
                                        .workspaceId(1)
                                        .body("Guidance.")
                                        .build(),
                                FeedbackSendAction.RETRACT,
                                List.of(posted(id, first, 0, "note-1"), posted(id, second, 1, "note-2")),
                                1),
                        target,
                        OWNER);

        assertThat(places)
                .containsOnly(
                        entry(new SummaryReceipt("note-1", null), target),
                        entry(new SummaryReceipt("note-2", null), renamed));
    }

    @Test
    void shouldAdmitNoCorrectionWhenTheActionRefusesItsWrite() {
        var writer = mock(SummaryCommentWriter.class);
        var tx = mock(CopyCorrectionTransactions.class);
        UUID id = UUID.randomUUID(), copyId = UUID.randomUUID();
        var owner = new ActionAttempt(
                OWNER.id(),
                1L,
                FeedbackSendAdapter.KIND,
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
        var visibility = mock(FeedbackVisibilityService.class);
        when(visibility.withdrawn(1, id)).thenReturn(true);
        new PostedCopyCorrector(
                        mock(FeedbackCopyRepository.class),
                        visibility,
                        List.of(writer),
                        List.of(),
                        tx,
                        FeedbackTargetResolverMocks.unmoved())
                .correct(
                        new FeedbackSendTransactions.Attempt(
                                Feedback.builder().id(id).workspaceId(1).build(),
                                FeedbackSendAction.RETRACT,
                                List.of(posted(id, copyId, 0, "note-1")),
                                1),
                        mock(CommentTarget.class),
                        owner);
        verify(tx, never()).admitCorrection(anyLong(), any(), any(), any());
        verify(writer, never()).updateSummary(any(), any(), any());
    }

    private static FeedbackCopy posted(UUID feedbackId, UUID copyId, int position, String ref) {
        return FeedbackCopy.builder()
                .id(copyId)
                .feedbackId(feedbackId)
                .workspaceId(1)
                .position(position)
                .kind(FeedbackCopyKind.SUMMARY)
                .state(FeedbackCopyState.POSTED)
                .externalRef(ref)
                .writeKey(copyId.toString())
                .writeMarker(FeedbackTestMarkers.copyMarker(copyId))
                .build();
    }
}
