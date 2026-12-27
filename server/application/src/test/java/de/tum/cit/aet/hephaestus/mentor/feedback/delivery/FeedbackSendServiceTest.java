package de.tum.cit.aet.hephaestus.mentor.feedback.delivery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.delivery.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.delivery.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.delivery.action.ActionKind;
import de.tum.cit.aet.hephaestus.delivery.action.ActionResult;
import de.tum.cit.aet.hephaestus.delivery.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.delivery.egress.OutboundEgressSuppressedException;
import de.tum.cit.aet.hephaestus.delivery.spi.CommentBatch;
import de.tum.cit.aet.hephaestus.delivery.spi.CommentTarget;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyDisposition;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyNotSentReason;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyReceipt;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyUpdateReceipt;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyWriteFence;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyWriteResult;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.delivery.spi.InlineCommentWriter;
import de.tum.cit.aet.hephaestus.mentor.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopy;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopyReadback;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackGate;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackProviderReadback;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackSendQueue;
import de.tum.cit.aet.hephaestus.mentor.feedback.metrics.FeedbackMetrics;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.platform.egress.SilentModeQuery;
import de.tum.cit.aet.hephaestus.testconfig.FeedbackTestMarkers;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.LiveHead;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

@Tag("unit")
class FeedbackSendServiceTest {

    final FeedbackSendTransactions transactions = mock(FeedbackSendTransactions.class);
    final FeedbackTargetResolver targets = FeedbackTargetResolverMocks.unmoved();
    final FeedbackGate gate = mock(FeedbackGate.class);
    final UUID id = UUID.randomUUID();
    final UUID copyId = UUID.randomUUID();
    final ObjectNode payload = JsonNodeFactory.instance.objectNode();
    final ActionAttempt owner = new ActionAttempt(
            UUID.randomUUID(),
            1L,
            ActionKind.WORK_COMMENT,
            "feedback:" + id + ":1:POST",
            "v0:key",
            payload,
            1,
            1,
            false,
            false,
            null,
            proof -> proof.getAsBoolean(),
            null);
    final Feedback feedback = Feedback.builder()
            .id(id)
            .workspaceId(1)
            .developerId(2)
            .body("Add a focused test.")
            .build();
    final ItemRef item = mock(ItemRef.class);
    final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    CommentTarget target;
    FeedbackSendService sender;

    @BeforeEach
    void setup() {
        target = mock(CommentTarget.class);
        when(item.kind()).thenReturn(new ItemKind("scm.issue"));
        when(target.item()).thenReturn(item);
        var integration = mock(WorkspaceConnectionRef.class);
        when(integration.kind()).thenReturn(IntegrationKind.GITHUB);
        when(target.integration()).thenReturn(integration);
        when(targets.resolve(feedback)).thenReturn(target);
        when(targets.resolveExisting(feedback)).thenReturn(target);
        sender = new FeedbackSendService(
                transactions,
                targets,
                List.of(),
                mock(PostedCopyCorrector.class),
                new FeedbackReadbackMeters(meters),
                mock(FeedbackProviderReadback.class),
                mock(FeedbackOwnCopyEditor.class),
                gate,
                mock(SilentModeQuery.class),
                Clock.systemUTC());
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

    private FeedbackCopy neverTaken() {
        return FeedbackCopy.builder()
                .id(copyId)
                .workspaceId(1)
                .feedbackId(id)
                .kind(FeedbackCopyKind.SUMMARY)
                .state(FeedbackCopyState.PLANNED)
                .readback(FeedbackCopyReadback.ABSENT)
                .build();
    }

    void attempt(FeedbackCopyState state) {
        when(transactions.claim(eq(1L), eq(id), eq(owner)))
                .thenReturn(new FeedbackSendTransactions.Attempt(
                        feedback, FeedbackSendAction.POST, List.of(copy(state)), 1));
    }

    /** The send of an edit, whose editor finds {@code limit}. */
    private ActionResult edited(ActionAttempt attempt, ProviderReply.ThrottleException limit, boolean writes) {
        var editor = mock(FeedbackOwnCopyEditor.class);
        when(editor.edit(any(), eq(target), eq(attempt), any())).thenAnswer(call -> {
            if (writes)
                assertThat(call.<FirstWrite>getArgument(3).begin(() -> true)).isTrue();
            return limit;
        });
        when(transactions.claim(eq(1L), eq(id), eq(attempt)))
                .thenReturn(new FeedbackSendTransactions.Attempt(
                        feedback, FeedbackSendAction.EDIT, List.of(copy(FeedbackCopyState.PLANNED)), 1));
        return editing(editor).send(attempt);
    }

    private FeedbackSendService editing(FeedbackOwnCopyEditor editor) {
        return new FeedbackSendService(
                transactions,
                targets,
                List.of(),
                mock(PostedCopyCorrector.class),
                new FeedbackReadbackMeters(meters),
                mock(FeedbackProviderReadback.class),
                editor,
                gate,
                mock(SilentModeQuery.class),
                Clock.systemUTC());
    }

    private ActionAttempt started() {
        return started(2);
    }

    private ActionAttempt started(int attempt) {
        return new ActionAttempt(
                owner.id(),
                1L,
                ActionKind.WORK_COMMENT,
                "feedback:" + id + ":1:EDIT",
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

    @Test
    void shouldKeepTheAttemptOfAnEditThatWaitsForTheProvider() {
        var limit = new ProviderReply.ThrottleException(Instant.now().plusSeconds(600));

        assertThat(edited(owner, limit, false)).isEqualTo(new ActionResult.Defer(FeedbackSendService.LIMITED));

        verify(transactions, never()).finish(anyLong(), any(), any());
        verify(transactions, never()).error(anyLong(), any(), any());
    }

    @Test
    void shouldNotUseUpTheAttemptsOfAStartedEditWhenTheLimitNamesNoEnd() {
        var limit = new ProviderReply.ThrottleException(Instant.now());

        assertThat(edited(owner, limit, true)).isEqualTo(new ActionResult.Reread(FeedbackSendService.LIMITED));
    }

    @Test
    void shouldComeBackToAnEditWhenSomebodyChangesTheDevelopersPlaceNow() {
        assertThat(busyEdit(owner)).isEqualTo(new ActionResult.Retry(ActionExecutor.backoff(owner.attempt())));
        assertThat(busyEdit(started())).isEqualTo(new ActionResult.Reread(FeedbackSendService.LIMITED));

        verify(transactions, never()).finish(anyLong(), any(), any());
        verify(transactions, never()).error(anyLong(), any(), any());
    }

    private ActionResult busyEdit(ActionAttempt attempt) {
        var editor = mock(FeedbackOwnCopyEditor.class);
        when(editor.edit(any(), eq(target), eq(attempt), any())).thenAnswer(call -> {
            assertThat(call.<FirstWrite>getArgument(3).begin(() -> {
                        throw new FirstWrite.DeveloperBusy();
                    }))
                    .isFalse();
            return null;
        });
        when(transactions.claim(eq(1L), eq(id), eq(attempt)))
                .thenReturn(new FeedbackSendTransactions.Attempt(
                        feedback, FeedbackSendAction.EDIT, List.of(copy(FeedbackCopyState.PLANNED)), 1));
        return editing(editor).send(attempt);
    }

    /** The finish would fail the copies that wait, and a shorter wait would use up the attempts during the limit. */
    @Test
    void shouldContinueAStartedEditWhenTheLimitEnds() {
        var limit = new ProviderReply.ThrottleException(Instant.now().plusSeconds(600));

        for (var result : List.of(edited(owner, limit, true), edited(started(), limit, false)))
            assertThat(result)
                    .isInstanceOfSatisfying(
                            ActionResult.Reread.class,
                            reread -> assertThat(reread.after())
                                    .isBetween(Duration.ofMinutes(9), Duration.ofMinutes(11)));

        verify(transactions, never()).finish(anyLong(), any(), any());
        verify(transactions, never()).error(anyLong(), any(), any());
    }

    /** The finish decides the end from the copies. A reread would end it uncertain, which raises an alert. */
    @Test
    void shouldFinishAnEditThatWaitsAtItsLastAttempt() {
        var last = started(FeedbackSendQueue.MAX_ATTEMPTS);
        when(transactions.finish(1L, id, last)).thenReturn(new ActionResult.Done(null));

        assertThat(edited(last, new ProviderReply.ThrottleException(Instant.now()), false))
                .isEqualTo(new ActionResult.Done(null));
    }

    /**
     * Withheld copies would leave the feedback delivered, with the old words on the work. The action of an admin's retry
     * has started no write itself. A copy that the provider never took has no write fence: only its readback tells of
     * the try.
     */
    @ParameterizedTest
    @CsvSource({"true,true", "false,true", "false,false"})
    void shouldFailTheRestOfAnEditWhenTheConnectionEndsWhileItWaits(boolean writtenByThisAction, boolean fenced) {
        var gone = mock(FeedbackTargetResolver.TargetUnavailable.class);
        when(gone.reason()).thenReturn(FeedbackStopReason.ITEM_NOT_VISIBLE);
        var attempt = writtenByThisAction ? started() : owner;
        when(transactions.claim(eq(1L), eq(id), eq(attempt)))
                .thenReturn(new FeedbackSendTransactions.Attempt(
                        feedback,
                        FeedbackSendAction.EDIT,
                        List.of(fenced ? copy(FeedbackCopyState.POSTED) : neverTaken()),
                        2));
        when(targets.resolveExisting(feedback)).thenThrow(gone);

        editing(mock(FeedbackOwnCopyEditor.class)).send(attempt);

        verify(transactions).error(1L, id, attempt);
        verify(transactions, never()).refuseTarget(anyLong(), any(), any(), any());
        verify(transactions).finish(1L, id, attempt);
    }

    @Test
    void shouldSyncTheSourcesBeforeTheClaimSoTheLockedCheckReadsACurrentMirror() {
        attempt(FeedbackCopyState.PLANNED);

        sender.send(owner);

        var order = inOrder(gate, transactions);
        order.verify(gate).syncSources(1L, id);
        order.verify(transactions).claim(eq(1L), eq(id), eq(owner));
    }

    @Test
    void shouldLeaveSourcesThatCannotBeSyncedToTheOutboxRetryInsteadOfWithholding() {
        var unreachable = new IllegalStateException("The provider cannot be reached");
        doThrow(unreachable).when(gate).syncSources(1L, id);

        assertThatThrownBy(() -> sender.send(owner)).isSameAs(unreachable);
        verify(transactions, never()).claim(anyLong(), any(), any());
    }

    /** A repeated check names no earlier send when the outbox no longer keeps that one. */
    @Test
    void shouldNeedCurrentSourcesOnlyForASendThatWritesACopy() {
        attempt(FeedbackCopyState.WRITE_STARTED);
        var unavailable = new ItemCaptureException(ItemCaptureCode.SOURCE_NOT_READY, "Unavailable");
        doThrow(unavailable).when(gate).syncSources(1L, id);

        sender.send(owner);
        verify(transactions).claim(1L, id, owner);

        payload.put(FeedbackSendQueue.COPY_LANE, "work:7:3");
        assertThatThrownBy(() -> sender.send(owner)).isSameAs(unavailable);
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
        verify(transactions, never()).fence(anyLong(), any(), any(), anyList(), anyList());
    }

    @Test
    void shouldWithholdAPlannedIssueCopyAtOnceWithoutAProviderCall() {
        attempt(FeedbackCopyState.PLANNED);
        when(transactions.finish(1L, id, owner)).thenReturn(new ActionResult.Done(null));

        var result = sender.send(owner);

        assertThat(result).isEqualTo(new ActionResult.Done(null));
        verify(transactions).withholdCopies(1L, id, owner, List.of(copyId), FeedbackStopReason.RECIPIENT_UNAVAILABLE);
        verify(transactions, never()).fence(anyLong(), any(), any(), anyList(), anyList());
        verify(transactions, never()).receipt(anyLong(), any(), any(), anyList());
        verify(transactions, never()).error(anyLong(), any(), any());
    }

    @Test
    void shouldNeverSendAConfirmedIssueCopyAgain() {
        attempt(FeedbackCopyState.POSTED);
        sender.send(owner);
        verify(transactions, never()).unconfirmed(anyLong(), any(), any(), any(), any());
        verify(transactions, never()).withholdCopies(anyLong(), any(), any(), anyList(), any());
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
        when(item.kind()).thenReturn(new ItemKind("scm.pull_request"));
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
                new FeedbackReadbackMeters(meters),
                mock(FeedbackProviderReadback.class),
                mock(FeedbackOwnCopyEditor.class),
                gate,
                mock(SilentModeQuery.class),
                Clock.systemUTC());
    }

    @Test
    void shouldSendTheSummaryAndNotesOfAPullRequestAsOnePackage() {
        var sender = pullRequest(List.of(notes), FeedbackCopyState.PLANNED, FeedbackCopyState.PLANNED);
        var posted = List.of(
                new CopyReceipt(copyId, CopyDisposition.POSTED, "PRR_1", null, true, null),
                new CopyReceipt(noteId, CopyDisposition.POSTED, "PRRC_1", null, true, null));
        when(notes.postPackage(eq(target), any(), any())).thenReturn(CopyWriteResult.of(posted));
        sender.send(owner);
        ArgumentCaptor<CommentBatch> sent = ArgumentCaptor.captor();
        verify(notes, times(1)).postPackage(eq(target), sent.capture(), any());
        assertThat(sent.getValue().copyIds()).containsExactly(copyId, noteId);
        assertThat(sent.getValue().summary()).isNotNull();
        verify(transactions).receipt(eq(1L), eq(id), eq(owner), eq(posted));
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

    @Test
    void shouldReadTheProviderHeadOnceBeforeItWritesAPackage() {
        var sender = pullRequest(List.of(notes), FeedbackCopyState.PLANNED, FeedbackCopyState.PLANNED);
        when(notes.postPackage(eq(target), any(), any())).thenReturn(CopyWriteResult.of(List.of()));
        sender.send(owner);
        var order = inOrder(notes);
        order.verify(notes).liveHead(target);
        order.verify(notes).postPackage(eq(target), any(), any());
        verify(notes, times(1)).liveHead(any());
    }

    @Test
    void shouldWriteAPackageToThePlaceThatWorkKnowsAfterTheHeadWasRead() {
        var sender = pullRequest(List.of(notes), FeedbackCopyState.PLANNED, FeedbackCopyState.PLANNED);
        var renamed = mock(CommentTarget.class);
        when(notes.liveHead(target)).thenAnswer(call -> {
            when(targets.current(target)).thenReturn(renamed);
            return LiveHead.CURRENT;
        });
        var places = new ArrayList<CommentTarget>();
        when(notes.postPackage(any(), any(), any())).thenAnswer(call -> {
            places.add(call.getArgument(0));
            return CopyWriteResult.of(List.of());
        });

        sender.send(owner);

        assertThat(places).containsExactly(renamed);
    }

    @Test
    void shouldWithholdWithoutWritingWhenTheProviderHeadMovedPastTheReviewedVersion() {
        var sender = pullRequest(List.of(notes), FeedbackCopyState.PLANNED, FeedbackCopyState.PLANNED);
        when(notes.liveHead(target)).thenReturn(LiveHead.MOVED);
        sender.send(owner);
        verify(transactions).refuseTarget(1L, id, owner, FeedbackStopReason.WORK_CHANGED);
        verify(notes, never()).postPackage(any(), any(), any());
        verify(transactions, never()).fencePackage(anyLong(), any(), any(), anyList(), anyList());
    }

    @Test
    void shouldStopWithoutWritingWhenTheProviderHoldsAnotherItemAtTheReviewedNumber() {
        var sender = pullRequest(List.of(notes), FeedbackCopyState.PLANNED, FeedbackCopyState.PLANNED);
        when(notes.liveHead(target)).thenReturn(LiveHead.REPLACED);
        sender.send(owner);
        verify(transactions).refuseTarget(1L, id, owner, FeedbackStopReason.ITEM_GONE);
        verify(notes, never()).postPackage(any(), any(), any());
        verify(transactions, never()).fencePackage(anyLong(), any(), any(), anyList(), anyList());
    }

    @Test
    void shouldWriteNothingAndTryAgainLaterWhenTheProviderHeadCannotBeRead() {
        var sender = pullRequest(List.of(notes), FeedbackCopyState.PLANNED, FeedbackCopyState.PLANNED);
        when(notes.liveHead(target)).thenReturn(LiveHead.READ_FAILED);
        assertThat(sender.send(owner)).isInstanceOf(ActionResult.Retry.class);
        verify(notes, never()).postPackage(any(), any(), any());
        verify(transactions, never()).refuseTarget(anyLong(), any(), any(), any());
        verify(transactions, never()).fencePackage(anyLong(), any(), any(), anyList(), anyList());
        verify(transactions, never()).finish(anyLong(), any(), any());
    }

    @Test
    void shouldSpendNoAttemptWhileTheProviderLimitsTheSendBeforeItsFirstWrite() {
        var sender = pullRequest(List.of(notes), FeedbackCopyState.PLANNED, FeedbackCopyState.PLANNED);
        when(notes.liveHead(target)).thenReturn(LiveHead.RATE_LIMITED);
        assertThat(sender.send(owner)).isEqualTo(new ActionResult.Defer(FeedbackSendService.LIMITED));
        verify(notes, never()).postPackage(any(), any(), any());

        when(notes.liveHead(target)).thenReturn(LiveHead.CURRENT);
        var limited = List.of(
                CopyReceipt.notSent(copyId, CopyNotSentReason.RATE_LIMITED),
                CopyReceipt.notSent(noteId, CopyNotSentReason.RATE_LIMITED));
        when(notes.postPackage(eq(target), any(), any())).thenReturn(CopyWriteResult.of(limited));
        assertThat(sender.send(owner)).isEqualTo(new ActionResult.Defer(FeedbackSendService.LIMITED));
        verify(transactions).receipt(1L, id, owner, limited);
        verify(transactions, never()).finish(anyLong(), any(), any());
    }

    @Test
    void shouldKeepEachCopyPlannedWhenSomebodyChangesTheDevelopersPlaceNow() {
        var sender = pullRequest(List.of(notes), FeedbackCopyState.PLANNED, FeedbackCopyState.PLANNED);
        when(transactions.fencePackage(anyLong(), any(), any(), anyList(), anyList()))
                .thenThrow(new FirstWrite.DeveloperBusy());
        when(notes.postPackage(eq(target), any(), any())).thenAnswer(call -> {
            assertThat(call.<CopyWriteFence>getArgument(2).beforeCreate(List.of(copyId, noteId), List.of()))
                    .isFalse();
            return CopyWriteResult.of(List.of(
                    CopyReceipt.notSent(copyId, CopyNotSentReason.FENCE_REFUSED),
                    CopyReceipt.notSent(noteId, CopyNotSentReason.FENCE_REFUSED)));
        });

        assertThat(sender.send(owner)).isEqualTo(new ActionResult.Retry(ActionExecutor.backoff(owner.attempt())));
        verify(transactions, times(FirstWrite.TRIES)).fencePackage(anyLong(), any(), any(), anyList(), anyList());

        verify(transactions, never()).receipt(anyLong(), any(), any(), anyList());
        verify(transactions, never()).withholdCopies(anyLong(), any(), any(), anyList(), any());
        verify(transactions, never()).finish(anyLong(), any(), any());
    }

    /** After the start only a readback may settle the copies, and a permanent failure repeats at each attempt. */
    @ParameterizedTest
    @CsvSource({"false,true,true", "true,true,false", "false,false,false"})
    void shouldLeaveTheSendToTheOutboxOnlyWhenTheDatabaseFailsForAShortTimeBeforeTheFirstWrite(
            boolean started, boolean shortOutage, boolean triesAgain) {
        var failure = shortOutage
                ? new CannotAcquireLockException("lock timeout")
                : new DataIntegrityViolationException("a row is not valid");
        var sender = pullRequest(List.of(notes), FeedbackCopyState.PLANNED, FeedbackCopyState.PLANNED);
        when(transactions.fencePackage(anyLong(), any(), any(), anyList(), anyList()))
                .thenReturn(true);
        when(notes.postPackage(eq(target), any(), any())).thenAnswer(call -> {
            if (started)
                assertThat(call.<CopyWriteFence>getArgument(2).beforeCreate(List.of(copyId, noteId), List.of()))
                        .isTrue();
            throw failure;
        });
        when(transactions.finish(1L, id, owner)).thenReturn(new ActionResult.Done(null));

        if (triesAgain) assertThatThrownBy(() -> sender.send(owner)).isSameAs(failure);
        else assertThat(sender.send(owner)).isEqualTo(new ActionResult.Done(null));

        verify(transactions, times(triesAgain ? 0 : 1)).error(1L, id, owner);
        verify(transactions, times(triesAgain ? 0 : 1)).finish(1L, id, owner);
    }

    @Test
    void shouldSettleASendThatTheProviderLimitedAfterAPostedCopy() {
        var sender = pullRequest(List.of(notes), FeedbackCopyState.PLANNED, FeedbackCopyState.PLANNED);
        when(notes.postPackage(eq(target), any(), any()))
                .thenReturn(CopyWriteResult.of(List.of(
                        new CopyReceipt(copyId, CopyDisposition.POSTED, "PRR_1", null, true, null),
                        CopyReceipt.notSent(noteId, CopyNotSentReason.RATE_LIMITED))));

        sender.send(owner);

        verify(transactions).finish(1L, id, owner);
    }

    @ParameterizedTest(name = "reconciling: {0}")
    @ValueSource(booleans = {false, true})
    void shouldDeferBeforeTargetResolutionWhenSilentModeHoldsReadback(boolean reconciling) {
        var silent = mock(SilentModeQuery.class);
        when(silent.isSilentModeEngaged()).thenReturn(true);
        when(item.kind()).thenReturn(new ItemKind("scm.pull_request"));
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
                new FeedbackReadbackMeters(meters),
                mock(FeedbackProviderReadback.class),
                mock(FeedbackOwnCopyEditor.class),
                gate,
                silent,
                Clock.systemUTC());

        assertThat(sender.send(owner)).isEqualTo(new ActionResult.Defer(FeedbackSendService.SILENCED));
        if (reconciling) verify(gate, never()).syncSources(1L, id);
        verify(targets, never()).resolve(any());
        verify(targets, never()).resolveExisting(any());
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
                        feedback, FeedbackSendAction.EDIT, List.of(copy(FeedbackCopyState.WRITE_STARTED)), 1));
        var sender = new FeedbackSendService(
                transactions,
                targets,
                List.of(),
                mock(PostedCopyCorrector.class),
                new FeedbackReadbackMeters(meters),
                mock(FeedbackProviderReadback.class),
                mock(FeedbackOwnCopyEditor.class),
                gate,
                silent,
                Clock.systemUTC());

        assertThat(sender.send(attempt)).isEqualTo(new ActionResult.Defer(FeedbackSendService.SILENCED));
    }

    @Test
    void shouldWithholdFeedbackWhenSilentModeStopsTheWriteItself() {
        when(item.kind()).thenReturn(new ItemKind("scm.pull_request"));
        when(notes.kind()).thenReturn(IntegrationKind.GITHUB);
        when(notes.liveHead(target)).thenReturn(LiveHead.CURRENT);
        when(notes.postPackage(eq(target), any(), any())).thenThrow(new OutboundEgressSuppressedException("test"));
        when(transactions.claim(eq(1L), eq(id), eq(owner)))
                .thenReturn(new FeedbackSendTransactions.Attempt(
                        feedback, FeedbackSendAction.POST, List.of(copy(FeedbackCopyState.PLANNED)), 1));

        silentSender(mock(PostedCopyCorrector.class)).send(owner);

        verify(transactions).refuseTarget(1L, id, owner, FeedbackStopReason.INSTANCE_SILENCED);
        verify(transactions, never()).error(anyLong(), any(), any());
        verify(transactions).finish(1L, id, owner);
    }

    @Test
    void shouldKeepAWithdrawalWaitingWhenSilentModeStopsTheWriteItself() {
        var corrector = mock(PostedCopyCorrector.class);
        doThrow(new OutboundEgressSuppressedException("test")).when(corrector).correct(any(), any(), any());
        when(transactions.claim(eq(1L), eq(id), eq(owner)))
                .thenReturn(new FeedbackSendTransactions.Attempt(
                        feedback, FeedbackSendAction.RETRACT, List.of(copy(FeedbackCopyState.POSTED)), 1));

        assertThat(silentSender(corrector).send(owner)).isEqualTo(new ActionResult.Defer(FeedbackSendService.SILENCED));
        verify(transactions, never()).error(anyLong(), any(), any());
        verify(transactions, never()).refuseTarget(anyLong(), any(), any(), any());
        verify(transactions, never()).finish(anyLong(), any(), any());
    }

    private FeedbackSendService silentSender(PostedCopyCorrector corrector) {
        var silent = mock(SilentModeQuery.class);
        when(silent.isSilentModeEngaged()).thenReturn(true);
        return new FeedbackSendService(
                transactions,
                targets,
                List.of(notes),
                corrector,
                new FeedbackReadbackMeters(meters),
                mock(FeedbackProviderReadback.class),
                mock(FeedbackOwnCopyEditor.class),
                gate,
                silent,
                Clock.systemUTC());
    }

    @Test
    void shouldDeferTheReadbackWhenSilentModeEngagesAfterTheSendResolvedItsTarget() {
        var silent = mock(SilentModeQuery.class);
        // Free before the send contacts the provider, engaged by the time it would read the package back.
        when(silent.isSilentModeEngaged()).thenReturn(false, true);
        when(item.kind()).thenReturn(new ItemKind("scm.pull_request"));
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
                new FeedbackReadbackMeters(meters),
                mock(FeedbackProviderReadback.class),
                mock(FeedbackOwnCopyEditor.class),
                gate,
                silent,
                Clock.systemUTC());

        assertThat(sender.send(owner)).isEqualTo(new ActionResult.Defer(FeedbackSendService.SILENCED));
        verify(notes, never()).findPosted(any(), any());
        verify(transactions, never()).recordUnrecordedWrites(anyLong(), any(), any());
        verify(transactions, never()).finish(anyLong(), any(), any());
    }

    /**
     * The notifying write starts only with the write margin of the lease left, so it ends before a reclaim can read
     * the package back and decide it absent while the request may still land.
     */
    @Test
    void shouldNotSendTheNotifyingWriteOnceTheLeaseHasLessThanTheWriteMarginLeft() {
        var margin = new AtomicInteger(1);
        var leased = new ActionAttempt(
                owner.id(),
                1L,
                ActionKind.WORK_COMMENT,
                owner.idempotencyKey(),
                "v0:key",
                JsonNodeFactory.instance.objectNode(),
                1,
                1,
                false,
                false,
                null,
                proof -> margin.getAndDecrement() > 0 && proof.getAsBoolean(),
                null);
        when(item.kind()).thenReturn(new ItemKind("scm.pull_request"));
        when(transactions.claim(eq(1L), eq(id), eq(leased)))
                .thenReturn(new FeedbackSendTransactions.Attempt(
                        feedback,
                        FeedbackSendAction.POST,
                        List.of(copy(FeedbackCopyState.PLANNED), note(FeedbackCopyState.PLANNED)),
                        1));
        when(transactions.fencePackage(anyLong(), any(), eq(leased), anyList(), anyList()))
                .thenReturn(true);
        var steps = new ArrayList<String>();
        var staging = new StagingWriter(steps);
        var sender = new FeedbackSendService(
                transactions,
                targets,
                List.of(staging),
                mock(PostedCopyCorrector.class),
                new FeedbackReadbackMeters(meters),
                mock(FeedbackProviderReadback.class),
                mock(FeedbackOwnCopyEditor.class),
                gate,
                mock(SilentModeQuery.class),
                Clock.systemUTC());

        sender.send(leased);

        assertThat(steps).containsExactly("fenced", "staged", "staged", "refused before notifying");
        verify(transactions)
                .receipt(
                        1L,
                        id,
                        leased,
                        List.of(
                                CopyReceipt.notSent(copyId, CopyNotSentReason.FENCE_REFUSED),
                                CopyReceipt.notSent(noteId, CopyNotSentReason.FENCE_REFUSED)));
    }

    /** The deadline passes while the copies refuse: their stop reason is not stored, so the outbox ends the action. */
    @Test
    void shouldAbandonTheSendWhenTheRefusalOfItsCopiesRollsBack() {
        var late = new ActionAttempt(
                owner.id(),
                1L,
                ActionKind.WORK_COMMENT,
                owner.idempotencyKey(),
                "v0:key",
                JsonNodeFactory.instance.objectNode(),
                1,
                1,
                false,
                false,
                null,
                proof -> {
                    TransactionSynchronizationManager.initSynchronization();
                    try {
                        return proof.getAsBoolean();
                    } finally {
                        TransactionSynchronizationManager.clearSynchronization();
                    }
                },
                null);
        when(item.kind()).thenReturn(new ItemKind("scm.pull_request"));
        when(transactions.claim(eq(1L), eq(id), eq(late)))
                .thenReturn(new FeedbackSendTransactions.Attempt(
                        feedback, FeedbackSendAction.POST, List.of(copy(FeedbackCopyState.PLANNED)), 1));
        when(transactions.fencePackage(anyLong(), any(), eq(late), anyList(), anyList()))
                .thenReturn(false);
        var sender = new FeedbackSendService(
                transactions,
                targets,
                List.of(new StagingWriter(new ArrayList<>())),
                mock(PostedCopyCorrector.class),
                new FeedbackReadbackMeters(meters),
                mock(FeedbackProviderReadback.class),
                mock(FeedbackOwnCopyEditor.class),
                gate,
                mock(SilentModeQuery.class),
                Clock.systemUTC());

        assertThat(sender.send(late)).isEqualTo(new ActionResult.Abandoned());

        verify(transactions, never()).finish(anyLong(), any(), any());
    }

    /** Stages each note behind a staging check, then sends one notifying write behind the notifying check. */
    private static final class StagingWriter implements InlineCommentWriter {
        private final List<String> steps;

        StagingWriter(List<String> steps) {
            this.steps = steps;
        }

        @Override
        public IntegrationKind kind() {
            return IntegrationKind.GITHUB;
        }

        @Override
        public LiveHead liveHead(CommentTarget target) {
            return LiveHead.CURRENT;
        }

        @Override
        public CopyWriteResult postPackage(CommentTarget target, CommentBatch publication, CopyWriteFence fence) {
            if (!fence.beforeCreate(publication.copyIds(), List.of())) return CopyWriteResult.of(List.of());
            steps.add("fenced");
            for (int note = 0; note < 2; note++) {
                if (!fence.beforeCreate(List.of(), List.of())) return publication.attempted();
                steps.add("staged");
            }
            if (!fence.beforeNotify()) {
                steps.add("refused before notifying");
                return publication.notSent(CopyNotSentReason.FENCE_REFUSED);
            }
            steps.add("notified");
            return publication.attempted();
        }

        @Override
        public @Nullable List<CopyReceipt> findPosted(CommentTarget target, CommentBatch publication) {
            return null;
        }

        @Override
        public List<CopyUpdateReceipt> retract(CommentTarget target, List<CopyReceipt> copies) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<CopyUpdateReceipt> delete(CommentTarget target, List<CopyReceipt> copies) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<CopyUpdateReceipt> restore(CommentTarget target, List<RetractedNote> notes) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<CopyUpdateReceipt> editOwn(CommentTarget target, List<OwnedEdit> notes) {
            throw new UnsupportedOperationException();
        }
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

    @Test
    void shouldWithholdThePackageWhenNoWriterServesTheProvider() {
        var sender = pullRequest(List.of(), FeedbackCopyState.PLANNED, FeedbackCopyState.PLANNED);
        sender.send(owner);
        verify(transactions)
                .withholdCopies(
                        eq(1L),
                        eq(id),
                        eq(owner),
                        eq(List.of(copyId, noteId)),
                        eq(FeedbackStopReason.RECIPIENT_UNAVAILABLE));
    }
}
