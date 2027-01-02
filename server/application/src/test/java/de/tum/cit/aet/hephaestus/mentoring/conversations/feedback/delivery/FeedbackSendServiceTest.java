package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.delivery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionResult;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.context.commands.egress.OutboundEgressSuppressedException;
import de.tum.cit.aet.hephaestus.context.commands.spi.CommentBatch;
import de.tum.cit.aet.hephaestus.context.commands.spi.CommentTarget;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyDisposition;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyReceipt;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackNotSentException;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.context.commands.spi.InlineCommentWriter;
import de.tum.cit.aet.hephaestus.context.commands.spi.LiveHead;
import de.tum.cit.aet.hephaestus.context.connections.TestTool;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackCopy;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackSendQueue;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.metrics.FeedbackMetrics;
import de.tum.cit.aet.hephaestus.platform.egress.SilentModeQuery;
import de.tum.cit.aet.hephaestus.testconfig.FeedbackTestMarkers;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

@Tag("unit")
class FeedbackSendServiceTest {
    final UUID id = UUID.randomUUID();
    final UUID copyId = UUID.randomUUID();
    final ObjectNode payload = JsonNodeFactory.instance.objectNode();
    final ActionAttempt owner = attempt(FeedbackSendAction.POST);
    final Feedback feedback = Feedback.builder()
            .id(id)
            .workspaceId(1)
            .developerId(2)
            .body("Add a focused test.")
            .build();
    final FeedbackSendTransactions transactions = mock(FeedbackSendTransactions.class);
    final FeedbackTargetResolver targets = FeedbackTargetResolverMocks.unmoved();
    final CommentTarget.Item item = mock(CommentTarget.Item.class);
    final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    final EarlierCommentReadback earlierComments = mock(EarlierCommentReadback.class);
    CommentTarget target;
    FeedbackSendService sender;

    @BeforeEach
    void setup() {
        target = mock(CommentTarget.class);
        when(item.kind()).thenReturn("github.issue");
        when(target.item()).thenReturn(item);
        var integration = mock(WorkspaceConnectionRef.class);
        when(integration.kind()).thenReturn(IntegrationKind.GITHUB);
        when(target.integration()).thenReturn(integration);
        when(targets.resolve(feedback)).thenReturn(target);
        sender = new FeedbackSendService(
                transactions,
                targets,
                List.of(),
                mock(PostedCopyCorrector.class),
                new FeedbackReadbackMeters(meters, TestTool.catalog()),
                mock(SilentModeQuery.class),
                Clock.systemUTC(),
                earlierComments);
    }

    FeedbackCopy copy(FeedbackCopyState state) {
        return FeedbackCopy.builder()
                .id(copyId)
                .workspaceId(1)
                .feedbackId(id)
                .kind(FeedbackCopyKind.SUMMARY)
                .state(state)
                .writeStartedAt(
                        state == FeedbackCopyState.WRITE_STARTED || state == FeedbackCopyState.POSTED
                                ? Instant.EPOCH
                                : null)
                .writeKey(copyId.toString())
                .writeMarker(FeedbackTestMarkers.copyMarker(copyId))
                .build();
    }

    void attempt(FeedbackCopyState state) {
        when(transactions.claim(eq(1L), eq(id), eq(owner)))
                .thenReturn(new FeedbackSendTransactions.Attempt(
                        feedback, FeedbackSendAction.POST, List.of(copy(state)), 1));
    }

    /** The send of an edit, whose editor finds {@code limit}. */
    private ActionAttempt started() {
        return started(2);
    }

    private ActionAttempt started(int attempt) {
        return new ActionAttempt(
                owner.id(),
                1L,
                FeedbackSendAdapter.KIND,
                "feedback:" + id + ":1:POST",
                "v0:key",
                payload,
                attempt,
                2,
                true,
                false,
                null,
                proof -> proof.getAsBoolean(),
                null);
    }

    @ParameterizedTest
    @ValueSource(classes = {FeedbackTargetResolver.TargetUnavailable.class, FeedbackNotSentException.class})
    void shouldEndTheCheckOfAnEarlierCommentUnconfirmedWhenItsWorkIsOutOfReach(
            Class<? extends RuntimeException> failure) {
        attempt(FeedbackCopyState.WRITE_STARTED);
        payload.put(FeedbackSendQueue.CHECK_EARLIER_COMMENT, true);
        doThrow(mock(failure)).when(earlierComments).read(any(), eq(owner));
        when(transactions.finish(1L, id, owner)).thenReturn(new ActionResult.Reread(Duration.ofMinutes(5)));

        assertThat(sender.send(owner)).isEqualTo(new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED));
    }

    @Test
    void shouldEndAStartedIssueCopyUnconfirmedAtOnceWithoutAProviderCall() {
        attempt(FeedbackCopyState.WRITE_STARTED);
        when(transactions.finish(1L, id, owner)).thenReturn(new ActionResult.Reread(Duration.ofMinutes(5)));

        var result = sender.send(owner);

        assertThat(result).isEqualTo(new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED));
        verify(transactions)
                .unconfirmed(1L, id, owner, copyId, "The copy is on an issue and can no longer be read back.");
        verify(transactions, never()).error(anyLong(), any(), any());
        verify(transactions, never()).absent(anyLong(), any(), any(), any(), any());
        verify(transactions, never()).receipt(anyLong(), any(), any(), anyList());
    }

    @Test
    void shouldNeverSendAConfirmedIssueCopyAgain() {
        attempt(FeedbackCopyState.POSTED);
        sender.send(owner);
        verify(transactions, never()).unconfirmed(anyLong(), any(), any(), any(), any());
    }

    final InlineCommentWriter notes = mock(InlineCommentWriter.class);
    final UUID noteId = UUID.randomUUID();

    FeedbackCopy note(FeedbackCopyState state) {
        return FeedbackCopy.builder()
                .id(noteId)
                .workspaceId(1)
                .feedbackId(id)
                .kind(FeedbackCopyKind.LINE_NOTE)
                .position(1)
                .body("Name the failure you catch.")
                .path("src/App.java")
                .startLine(8)
                .endLine(8)
                .side(CitationSide.NEW)
                .state(state)
                .writeStartedAt(state == FeedbackCopyState.PLANNED ? null : Instant.EPOCH)
                .writeKey(noteId.toString())
                .writeMarker(FeedbackTestMarkers.copyMarker(noteId))
                .build();
    }

    FeedbackSendService pullRequest(
            List<InlineCommentWriter> writers, FeedbackCopyState summary, FeedbackCopyState line) {
        when(item.kind()).thenReturn("github.pull_request");
        when(notes.kind()).thenReturn(IntegrationKind.GITHUB);
        when(notes.liveHead(target)).thenReturn(LiveHead.CURRENT);
        when(transactions.claim(eq(1L), eq(id), eq(owner)))
                .thenReturn(new FeedbackSendTransactions.Attempt(
                        feedback, FeedbackSendAction.POST, List.of(copy(summary), note(line)), 1));
        return new FeedbackSendService(
                transactions,
                targets,
                writers,
                mock(PostedCopyCorrector.class),
                new FeedbackReadbackMeters(meters, TestTool.catalog()),
                mock(SilentModeQuery.class),
                Clock.systemUTC(),
                mock(EarlierCommentReadback.class));
    }

    @Test
    void shouldKeepTheCommandTargetAndSummaryMarkerWhenReadingBackAnUncertainSubmission() {
        when(target.commandCommentId()).thenReturn(87L);
        var sender = pullRequest(List.of(notes), FeedbackCopyState.WRITE_STARTED, FeedbackCopyState.POSTED);
        when(notes.findPosted(eq(target), any())).thenReturn(List.of());

        sender.send(owner);

        ArgumentCaptor<CommentTarget> read = ArgumentCaptor.captor();
        ArgumentCaptor<CommentBatch> publication = ArgumentCaptor.captor();
        verify(notes).findPosted(read.capture(), publication.capture());
        assertThat(read.getValue().commandCommentId()).isEqualTo(87L);
        var summary = Objects.requireNonNull(publication.getValue().summary());
        assertThat(summary.writeMarker()).isEqualTo(FeedbackTestMarkers.copyMarker(copyId));
        verify(notes, never()).postPackage(any(), any(), any());
    }

    @ParameterizedTest(name = "reconciling: {0}")
    @ValueSource(booleans = {false, true})
    void shouldDeferBeforeTargetResolutionWhenSilentModeHoldsReadback(boolean reconciling) {
        var silent = mock(SilentModeQuery.class);
        when(silent.isSilentModeEngaged()).thenReturn(true);
        when(item.kind()).thenReturn("github.pull_request");
        if (reconciling) payload.put("reconciles", UUID.randomUUID().toString());
        var state = FeedbackCopyState.WRITE_STARTED;
        when(transactions.claim(eq(1L), eq(id), eq(owner)))
                .thenReturn(new FeedbackSendTransactions.Attempt(
                        feedback, FeedbackSendAction.POST, List.of(copy(state)), 1));
        var sender = new FeedbackSendService(
                transactions,
                targets,
                List.of(notes),
                mock(PostedCopyCorrector.class),
                new FeedbackReadbackMeters(meters, TestTool.catalog()),
                silent,
                Clock.systemUTC(),
                mock(EarlierCommentReadback.class));

        assertThat(sender.send(owner)).isEqualTo(new ActionResult.Defer(FeedbackSendService.SILENCED));
        verify(targets, never()).resolve(any());
        verify(notes, never()).findPosted(any(), any());
        verify(transactions, never()).finish(anyLong(), any(), any());
    }

    @Test
    void shouldKeepTheMarkOfAStartedWriteWhenItsReadbackWaits() {
        var attempt = started();
        var silent = mock(SilentModeQuery.class);
        when(silent.isSilentModeEngaged()).thenReturn(true);
        when(transactions.claim(eq(1L), eq(id), eq(attempt)))
                .thenReturn(new FeedbackSendTransactions.Attempt(
                        feedback, FeedbackSendAction.POST, List.of(copy(FeedbackCopyState.WRITE_STARTED)), 1));
        var sender = new FeedbackSendService(
                transactions,
                targets,
                List.of(),
                mock(PostedCopyCorrector.class),
                new FeedbackReadbackMeters(meters, TestTool.catalog()),
                silent,
                Clock.systemUTC(),
                mock(EarlierCommentReadback.class));

        assertThat(sender.send(attempt)).isEqualTo(new ActionResult.Defer(FeedbackSendService.SILENCED));
    }

    @Test
    void shouldKeepAWithdrawalWaitingWhenSilentModeStopsTheWriteItself() {
        var withdrawal = attempt(FeedbackSendAction.RETRACT);
        var corrector = mock(PostedCopyCorrector.class);
        when(corrector.hasRemoval(any(), any())).thenReturn(true);
        doThrow(new OutboundEgressSuppressedException("test")).when(corrector).correct(any(), any(), any());
        when(transactions.claim(eq(1L), eq(id), eq(withdrawal)))
                .thenReturn(new FeedbackSendTransactions.Attempt(
                        feedback, FeedbackSendAction.RETRACT, List.of(copy(FeedbackCopyState.POSTED)), 1));

        assertThat(silentSender(corrector).send(withdrawal))
                .isEqualTo(new ActionResult.Defer(FeedbackSendService.SILENCED));
        verify(transactions, never()).error(anyLong(), any(), any());
        verify(transactions, never()).refuseTarget(anyLong(), any(), any(), any());
        verify(transactions, never()).finish(anyLong(), any(), any());
    }

    private ActionAttempt attempt(FeedbackSendAction action) {
        return new ActionAttempt(
                UUID.randomUUID(),
                1L,
                FeedbackSendAdapter.KIND,
                "feedback:" + id + ":1:" + action,
                "v0:key",
                payload,
                1,
                1,
                false,
                false,
                null,
                proof -> proof.getAsBoolean(),
                null);
    }

    private FeedbackSendService silentSender(PostedCopyCorrector corrector) {
        var silent = mock(SilentModeQuery.class);
        when(silent.isSilentModeEngaged()).thenReturn(true);
        return new FeedbackSendService(
                transactions,
                targets,
                List.of(notes),
                corrector,
                new FeedbackReadbackMeters(meters, TestTool.catalog()),
                silent,
                Clock.systemUTC(),
                mock(EarlierCommentReadback.class));
    }

    @Test
    void shouldDeferTheReadbackWhenSilentModeEngagesAfterTheSendResolvedItsTarget() {
        var silent = mock(SilentModeQuery.class);
        // Free before the send contacts the provider, engaged by the time it would read the package back.
        when(silent.isSilentModeEngaged()).thenReturn(false, true);
        when(item.kind()).thenReturn("github.pull_request");
        when(notes.kind()).thenReturn(IntegrationKind.GITHUB);
        when(transactions.claim(eq(1L), eq(id), eq(owner)))
                .thenReturn(new FeedbackSendTransactions.Attempt(
                        feedback,
                        FeedbackSendAction.POST,
                        List.of(copy(FeedbackCopyState.POSTED), note(FeedbackCopyState.WRITE_STARTED)),
                        1));
        var sender = new FeedbackSendService(
                transactions,
                targets,
                List.of(notes),
                mock(PostedCopyCorrector.class),
                new FeedbackReadbackMeters(meters, TestTool.catalog()),
                silent,
                Clock.systemUTC(),
                mock(EarlierCommentReadback.class));

        assertThat(sender.send(owner)).isEqualTo(new ActionResult.Defer(FeedbackSendService.SILENCED));
        verify(notes, never()).findPosted(any(), any());
        verify(transactions, never()).recordUnrecordedWrites(anyLong(), any(), any());
        verify(transactions, never()).finish(anyLong(), any(), any());
    }

    @Test
    void shouldOnlyReadBackAPackageWhoseSubmissionMayHaveHappened() {
        var sender = pullRequest(List.of(notes), FeedbackCopyState.POSTED, FeedbackCopyState.WRITE_STARTED);
        when(notes.findPosted(eq(target), any())).thenReturn(List.of());
        sender.send(owner);
        verify(notes, never()).postPackage(any(), any(), any());
        verify(notes, never()).liveHead(any());
        verify(transactions).absent(eq(1L), eq(id), eq(owner), eq(noteId), any());
        verify(transactions, never()).absent(eq(1L), eq(id), eq(owner), eq(copyId), any());
        assertThat(readbacks("absent")).isEqualTo(1);
        assertThat(readbacks("found") + readbacks("unknown")).isZero();
    }

    @Test
    void shouldCountEachCopyOfAReadBackPackageByWhatTheProviderShowed() {
        var sender = pullRequest(List.of(notes), FeedbackCopyState.WRITE_STARTED, FeedbackCopyState.WRITE_STARTED);
        when(notes.findPosted(eq(target), any()))
                .thenReturn(List.of(
                        new CopyReceipt(copyId, CopyDisposition.PRESERVED_EXISTING, "PRR_1", null, true, null),
                        CopyReceipt.attempted(noteId)));
        sender.send(owner);
        verify(notes, never()).postPackage(any(), any(), any());
        assertThat(readbacks("found")).isEqualTo(1);
        assertThat(readbacks("unknown")).isEqualTo(1);
        assertThat(readbacks("absent")).isZero();
    }

    @Test
    void shouldKeepTheOutcomeUnknownWhenReadbackIsInconclusive() {
        var sender = pullRequest(List.of(notes), FeedbackCopyState.WRITE_STARTED, FeedbackCopyState.WRITE_STARTED);
        when(notes.findPosted(eq(target), any())).thenReturn(null);
        sender.send(owner);
        verify(notes, never()).postPackage(any(), any(), any());
        verify(transactions, never()).receipt(anyLong(), any(), eq(owner), anyList());
        verify(transactions, never()).absent(anyLong(), any(), eq(owner), any(), any());
        assertThat(readbacks("unknown")).isEqualTo(2);
    }

    @Test
    void shouldRegisterEveryProviderAndOutcomeAtZeroWhenTheServerStarts() {
        assertThat(meters.find(FeedbackMetrics.FEEDBACK_READBACK).counters())
                .extracting(counter -> counter.getId().getTag("provider") + "/"
                        + counter.getId().getTag("outcome"))
                .containsExactlyInAnyOrder(
                        "github/found",
                        "github/absent",
                        "github/unknown",
                        "gitlab/found",
                        "gitlab/absent",
                        "gitlab/unknown");
    }

    private double readbacks(String outcome) {
        return meters.counter(FeedbackMetrics.FEEDBACK_READBACK, "provider", "github", "outcome", outcome)
                .count();
    }
}
