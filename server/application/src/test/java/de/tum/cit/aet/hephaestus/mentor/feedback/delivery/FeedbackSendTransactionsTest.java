package de.tum.cit.aet.hephaestus.mentor.feedback.delivery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.delivery.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.delivery.action.ActionKind;
import de.tum.cit.aet.hephaestus.delivery.action.ActionResult;
import de.tum.cit.aet.hephaestus.delivery.action.ActionState;
import de.tum.cit.aet.hephaestus.delivery.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.delivery.action.AgentActions;
import de.tum.cit.aet.hephaestus.delivery.action.UncertaintyResolution;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyDisposition;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyForm;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyNotSentReason;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyReceipt;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.mentor.feedback.CommandAnswers;
import de.tum.cit.aet.hephaestus.mentor.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopy;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopyReadback;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopyRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackMarkListener;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackOutcomes;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackPublicationContext;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackSendQueue;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackStoreService;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackVisibilityService;
import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.CopyCorrectionTransactions.CorrectionAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheck;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheckFacts;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheckStage;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.reviews.review.FeedbackReviews;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.spi.LiveHead;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import tools.jackson.databind.node.JsonNodeFactory;

@Tag("unit")
class FeedbackSendTransactionsTest {

    final FeedbackStoreService store = mock(FeedbackStoreService.class);
    final FeedbackRepository parents = mock(FeedbackRepository.class);
    final FeedbackCopyRepository copies = mock(FeedbackCopyRepository.class);
    final AgentActions actions = mock(AgentActions.class);
    final FeedbackVisibilityService visibility = mock(FeedbackVisibilityService.class);
    final Removals removals = mock(Removals.class);
    final FeedbackSendQueue sendQueue = mock(FeedbackSendQueue.class);
    final Instant now = Instant.EPOCH;
    final UUID id = UUID.randomUUID(), copyId = UUID.randomUUID();
    final Feedback row = Feedback.builder().id(id).workspaceId(1).developerId(2).build();
    final ActionAttempt owner = attempt(1), expired = attempt(2);
    final FeedbackSendTransactions transactions = new FeedbackSendTransactions(
            store,
            new FeedbackOutcomes(
                    new SimpleMeterRegistry(), parents, mock(FeedbackReviews.class), mock(CommandAnswers.class)),
            copies,
            actions,
            visibility,
            Clock.fixed(now, ZoneOffset.UTC),
            removals,
            sendQueue,
            mock(ItemIndexService.class),
            mock(FeedbackPublicationContext.class),
            parents,
            mock(FeedbackMarkListener.class));
    final CopyCorrectionTransactions corrections =
            new CopyCorrectionTransactions(store, copies, actions, visibility, removals, parents);

    @BeforeEach
    void setup() {
        when(store.lock(1, id)).thenReturn(row);
        when(parents.developerOf(id, 1)).thenReturn(Optional.of(2L));
        when(removals.holdForAccount(2, Removals.AccountWrite.CONTENT)).thenReturn(true);
        when(actions.holds(owner)).thenReturn(true);
        when(store.hold(row)).thenReturn(true);
    }

    /** A claimed post of the feedback; only {@link #owner} still holds its lease. */
    ActionAttempt attempt(long epoch) {
        return new ActionAttempt(
                UUID.randomUUID(),
                1L,
                ActionKind.DELIVER_FEEDBACK,
                "feedback:" + id + ":1:POST",
                "v0:key",
                JsonNodeFactory.instance.objectNode(),
                1,
                epoch,
                false,
                false,
                null,
                proof -> proof.getAsBoolean(),
                null);
    }

    /**
     * The clock has passed the settle time, but the provider read started before it: a write may have landed after
     * that read, so its empty answer proves nothing.
     */
    @Test
    void shouldNeverProveAbsenceFromAReadThatStartedBeforeTheWritesSettled() {
        var sent = now.minus(FeedbackSendTransactions.WRITE_SETTLED).minusSeconds(60);
        when(store.lock(1, id)).thenReturn(row);
        when(copies.findByIdAndWorkspaceId(copyId, 1))
                .thenReturn(Optional.of(FeedbackCopy.builder()
                        .id(copyId)
                        .feedbackId(id)
                        .state(FeedbackCopyState.WRITE_STARTED)
                        .writeSentAt(sent)
                        .build()));

        var early = sent.plus(FeedbackSendTransactions.WRITE_SETTLED).minusSeconds(1);
        assertThat(transactions.absent(1, id, owner, copyId, early)).isFalse();
        verify(copies, never()).recordAbsent(anyLong(), any(), any(), anyString());

        var settled = sent.plus(FeedbackSendTransactions.WRITE_SETTLED);
        assertThat(transactions.absent(1, id, owner, copyId, settled)).isTrue();
        verify(copies).recordAbsent(anyLong(), any(), any(), anyString());
        verify(copies, never()).recordNotWritten(anyLong(), any(), any(), anyString());
        verify(store, never()).check(any());
    }

    @Test
    void shouldRefuseAnExpiredOwnerBeforeOpeningAnyFence() {
        assertThat(transactions.fence(1, id, expired, List.of(copyId), List.of()))
                .isFalse();
        verify(copies, never()).beginWrite(anyLong(), any(), any(), any(), any(), any());
    }

    @Test
    void shouldDiscardTheHeadCheckFromAnExpiredOwner() {
        transactions.recordHeadCheck(1, id, expired, List.of(copyId), LiveHead.RATE_LIMITED);

        verify(copies, never()).recordPlannedError(anyLong(), any(), any(), any());
    }

    @Test
    void shouldFenceEachCopyAndExposeUnknownVisibilityBeforeTheCall() {
        when(store.check(row))
                .thenReturn(new FeedbackCheck(
                        FeedbackCheckStage.EGRESS,
                        true,
                        null,
                        now,
                        new FeedbackCheckFacts(0, 0, true, true, true, true, false, true, true, false)));
        when(copies.beginWrite(1, id, copyId, now, null, null)).thenReturn(1);
        assertThat(transactions.fence(1, id, owner, List.of(copyId), List.of())).isTrue();
        verify(parents).updateDelivery(1, id, FeedbackState.UNCONFIRMED, FeedbackStopReason.DELIVERY_UNCONFIRMED, null);
    }

    /** The write that publishes staged copies names none of them. */
    @Test
    void shouldNotPublishStagedCopiesWhenThePracticeWasStoppedAndResumed() {
        when(store.check(row)).thenReturn(allowed());
        when(store.stoppedSinceReview(row)).thenReturn(true);

        assertThat(transactions.fencePackage(1, id, owner, List.of(), List.of()))
                .isFalse();

        verify(store).withhold(row, FeedbackStopReason.PRACTICE_STOPPED);
        verify(copies, never()).recordWriteSent(anyLong(), any(), any());
    }

    @Test
    void shouldWithholdACopyThatWasNeverWrittenWhenThePracticeWasStoppedAndResumed() {
        when(copies.findByIdAndWorkspaceId(copyId, 1))
                .thenReturn(Optional.of(FeedbackCopy.builder()
                        .id(copyId)
                        .feedbackId(id)
                        .state(FeedbackCopyState.WRITE_STARTED)
                        .build()));
        when(store.check(row)).thenReturn(allowed());
        when(store.stoppedSinceReview(row)).thenReturn(true);

        transactions.receipt(1, id, owner, List.of(CopyReceipt.notSent(copyId, CopyNotSentReason.DRAFTS_DISCARDED)));

        verify(copies).withholdNotWritten(1, id, copyId, FeedbackStopReason.PRACTICE_STOPPED.name());
        verify(copies, never()).recordNotWritten(anyLong(), any(), any(), anyString());
    }

    @Test
    void shouldLeaveTheCopiesPlannedWhenSomebodyChangesTheDevelopersPlaceNow() {
        when(store.hold(row)).thenReturn(false);

        assertThatThrownBy(() -> transactions.fence(1, id, owner, List.of(copyId), List.of()))
                .isInstanceOf(FirstWrite.DeveloperBusy.class);

        verify(store, never()).check(any());
        verify(store, never()).withhold(any(), any());
        verify(copies, never()).beginWrite(anyLong(), any(), any(), any(), any(), any());
    }

    @ParameterizedTest
    @EnumSource(value = CopyNotSentReason.class, mode = EnumSource.Mode.EXCLUDE, names = "DRAFTS_DISCARDED")
    void shouldKeepTheWriterReasonOnThePlannedCopyUntilSettlement(CopyNotSentReason reason) {
        when(copies.findByIdAndWorkspaceId(copyId, 1))
                .thenReturn(Optional.of(FeedbackCopy.builder()
                        .id(copyId)
                        .feedbackId(id)
                        .state(FeedbackCopyState.PLANNED)
                        .build()));

        transactions.receipt(1, id, owner, List.of(CopyReceipt.notSent(copyId, reason)));

        assertThat(reason.error()).contains(reason.name()).doesNotContain("Provider proved");
        verify(copies).recordPlannedError(1, id, List.of(copyId), reason.error());
        verify(copies, never()).recordNotWritten(anyLong(), any(), any(), anyString());
    }

    @ParameterizedTest
    @EnumSource(CopyNotSentReason.class)
    void shouldRecordProviderProofOnlyAfterTheWriterDiscardedDrafts(CopyNotSentReason reason) {
        when(copies.findByIdAndWorkspaceId(copyId, 1))
                .thenReturn(Optional.of(FeedbackCopy.builder()
                        .id(copyId)
                        .feedbackId(id)
                        .state(FeedbackCopyState.WRITE_STARTED)
                        .build()));
        when(store.check(row))
                .thenReturn(new FeedbackCheck(
                        FeedbackCheckStage.EGRESS,
                        true,
                        null,
                        now,
                        new FeedbackCheckFacts(0, 0, true, true, true, true, false, true, true, false)));

        transactions.receipt(1, id, owner, List.of(CopyReceipt.notSent(copyId, reason)));

        if (reason == CopyNotSentReason.DRAFTS_DISCARDED)
            verify(copies).recordNotWritten(1, id, copyId, "Provider proved the copy was not created.");
        else verify(copies).recordNotWritten(1, id, copyId, reason.error());
        verify(copies, never()).recordAbsent(anyLong(), any(), any(), anyString());
    }

    @Test
    void shouldStartNoCopyAndEndASendThatALaterOneOvertook() {
        when(store.check(row)).thenReturn(allowed());
        when(sendQueue.overtaken(1, owner)).thenReturn(true);

        assertThat(transactions.fence(1, id, owner, List.of(copyId), List.of())).isFalse();
        assertThat(transactions.finish(1, id, owner))
                .isEqualTo(new ActionResult.Cancelled(ActionStopReason.SUPERSEDED));
        verify(copies, never()).beginWrite(anyLong(), any(), any(), any(), any(), any());
    }

    @Test
    void shouldNotTurnAnUnknownFailureFlagIntoKnownAbsence() {
        when(copies.findByIdAndWorkspaceId(copyId, 1))
                .thenReturn(Optional.of(FeedbackCopy.builder()
                        .id(copyId)
                        .feedbackId(id)
                        .state(FeedbackCopyState.WRITE_STARTED)
                        .build()));
        transactions.receipt(
                1, id, owner, List.of(new CopyReceipt(copyId, CopyDisposition.FAILED, null, null, null, null)));
        verify(copies, never()).recordNotWritten(anyLong(), any(), any(), anyString());
        verify(copies)
                .recordError(
                        1,
                        id,
                        copyId,
                        FeedbackStopReason.DELIVERY_UNCONFIRMED.name(),
                        FeedbackCopyReadback.UNKNOWN.name(),
                        "Provider visibility is unknown.");
    }

    @Test
    void shouldRejectAChangedProviderReferenceOnARecordedReceipt() {
        when(copies.findByIdAndWorkspaceId(copyId, 1))
                .thenReturn(Optional.of(FeedbackCopy.builder()
                        .id(copyId)
                        .feedbackId(id)
                        .state(FeedbackCopyState.POSTED)
                        .externalRef("first")
                        .build()));
        assertThatThrownBy(() -> transactions.receipt(
                        1,
                        id,
                        owner,
                        List.of(new CopyReceipt(copyId, CopyDisposition.POSTED, "other", null, true, null))))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void shouldRefuseAReceiptWithoutACommittedWriteFence() {
        when(copies.findByIdAndWorkspaceId(copyId, 1))
                .thenReturn(Optional.of(FeedbackCopy.builder()
                        .id(copyId)
                        .feedbackId(id)
                        .state(FeedbackCopyState.PLANNED)
                        .build()));
        assertThatThrownBy(() -> transactions.receipt(
                        1,
                        id,
                        owner,
                        List.of(new CopyReceipt(copyId, CopyDisposition.POSTED, "first", null, true, null))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldNotChangeASummaryIntoAnAnchoredCopyFromAProviderReceipt() {
        when(copies.findByIdAndWorkspaceId(copyId, 1))
                .thenReturn(Optional.of(FeedbackCopy.builder()
                        .id(copyId)
                        .feedbackId(id)
                        .kind(FeedbackCopyKind.SUMMARY)
                        .state(FeedbackCopyState.WRITE_STARTED)
                        .writeStartedAt(now)
                        .build()));
        assertThatThrownBy(() -> transactions.receipt(
                        1,
                        id,
                        owner,
                        List.of(new CopyReceipt(
                                copyId, CopyDisposition.FELL_BACK, "ref", null, true, CopyForm.FILE_NOTE))))
                .isInstanceOf(IllegalArgumentException.class);
        verify(copies, never()).confirmPosted(anyLong(), any(), any(), any(), any(), any(), anyString(), any());
    }

    @Test
    void shouldWithholdAsPersonSuppressedAndStartNoCopyWhenTheFenceCannotHoldTheRecipient() {
        when(removals.holdForAccount(2, Removals.AccountWrite.CONTENT)).thenReturn(false);
        assertThat(transactions.fence(1, id, owner, List.of(copyId), List.of())).isFalse();
        verify(store).withhold(row, FeedbackStopReason.PERSON_SUPPRESSED);
        verify(copies, never()).beginWrite(anyLong(), any(), any(), any(), any(), any());
    }

    @Test
    void shouldWithholdACorrectionWhenItCannotHoldTheRecipient() {
        when(removals.holdForAccount(2, Removals.AccountWrite.CONTENT)).thenReturn(false);
        assertThat(corrections.admitCorrection(1, id, owner, copyId, false)).isEqualTo(CorrectionAdmission.STOPPED);
        verify(store).withhold(row, FeedbackStopReason.PERSON_SUPPRESSED);
    }

    @Test
    void shouldAdmitACorrectionOnlyForTheCurrentLeaseHolder() {
        when(removals.holdForAccount(2, Removals.AccountWrite.CONTENT)).thenReturn(true);
        assertThat(corrections.admitCorrection(1, id, owner, copyId, false)).isEqualTo(CorrectionAdmission.ADMITTED);
        assertThat(corrections.admitCorrection(1, id, expired, copyId, false)).isEqualTo(CorrectionAdmission.STOPPED);
        verify(store, never()).withhold(any(), any());
    }

    @Test
    void shouldAdmitARemovalWhateverTheAccessIsNow() {
        when(store.check(row)).thenReturn(refused(FeedbackStopReason.NO_AI));
        assertThat(corrections.admitCorrection(1, id, owner, copyId, false)).isEqualTo(CorrectionAdmission.ADMITTED);
        verify(store, never()).check(any());
    }

    /** The access check of a restore comes after the waits for the developer's data and the feedback row. */
    @Test
    void shouldCheckARestoreAfterItsWaits() {
        when(store.check(row)).thenReturn(allowed());
        assertThat(corrections.admitCorrection(1, id, owner, copyId, true)).isEqualTo(CorrectionAdmission.ADMITTED);
        var order = inOrder(removals, store);
        order.verify(removals).holdForAccount(2, Removals.AccountWrite.CONTENT);
        order.verify(store).lock(1, id);
        order.verify(store).check(row);
        verify(copies, never()).recordError(anyLong(), any(), any(), any(), any(), any());
    }

    @Test
    void shouldRecordARefusedRestoreOnItsCopy() {
        when(store.check(row)).thenReturn(refused(FeedbackStopReason.NO_AI));
        assertThat(corrections.admitCorrection(1, id, owner, copyId, true)).isEqualTo(CorrectionAdmission.SKIPPED);
        verify(copies).refuseRestore(1, id, copyId, FeedbackStopReason.NO_AI.name());
    }

    @Test
    void shouldSkipARestoreThatAWithdrawalEndedDuringItsWaits() {
        when(visibility.withdrawn(1, id)).thenReturn(true);
        assertThat(corrections.admitCorrection(1, id, owner, copyId, true)).isEqualTo(CorrectionAdmission.SKIPPED);
        verify(store, never()).check(any());
        verify(copies, never()).recordError(anyLong(), any(), any(), any(), any(), any());
    }

    /** A refused restore stays withdrawn: the end of a later send does not queue it again, also once access returns. */
    @Test
    void shouldNotRestoreARefusedRestoreOnItsOwn() {
        when(store.check(row)).thenReturn(allowed());
        when(parents.lockByIdAndWorkspaceId(id, 1)).thenReturn(Optional.of(row));
        var copy = FeedbackCopy.builder()
                .id(copyId)
                .feedbackId(id)
                .workspaceId(1)
                .state(FeedbackCopyState.RETRACTED)
                .postedAt(now)
                .externalRef("note-1");
        when(copies.lockByFeedbackId(1, id))
                .thenReturn(List.of(copy.stopReason(FeedbackStopReason.NO_AI).build()));
        transactions.ended(1, id, ActionState.DONE, ActionStopReason.COMPLETED, false);
        verify(sendQueue, never()).follow(any(), any());

        // Without the recorded refusal, the same copy asks for its restore.
        when(copies.lockByFeedbackId(1, id))
                .thenReturn(List.of(copy.stopReason(null).build()));
        transactions.ended(1, id, ActionState.DONE, ActionStopReason.COMPLETED, false);
        verify(sendQueue).follow(row, FeedbackSendAction.RETRACT);
    }

    /** Such an end would otherwise hold back every later send of the same work, and nobody could prove it. */
    @ParameterizedTest
    @CsvSource({"POSTED, 1", "WRITE_STARTED, 0"})
    void shouldReleaseTheWorkWhenTheAttemptsEndWithEachStartedWriteKnown(FeedbackCopyState started, int released) {
        when(parents.lockByIdAndWorkspaceId(id, 1)).thenReturn(Optional.of(row));
        boolean posted = started == FeedbackCopyState.POSTED;
        when(copies.lockByFeedbackId(1, id))
                .thenReturn(List.of(
                        FeedbackCopy.builder()
                                .id(copyId)
                                .feedbackId(id)
                                .workspaceId(1)
                                .state(started)
                                .writeStartedAt(now)
                                .postedAt(posted ? now : null)
                                .externalRef(posted ? "note-1" : null)
                                .build(),
                        FeedbackCopy.builder()
                                .id(UUID.randomUUID())
                                .feedbackId(id)
                                .workspaceId(1)
                                .state(FeedbackCopyState.PLANNED)
                                .build()));
        var action = UUID.randomUUID();
        when(actions.unresolvedWithKeyPrefix(1, FeedbackSendQueue.ownerPrefix(id)))
                .thenReturn(Optional.of(action));

        transactions.ended(1, id, ActionState.UNCERTAIN, ActionStopReason.WRITE_UNCONFIRMED, false);

        verify(actions, times(released)).resolveUncertainty(1, action, UncertaintyResolution.FOUND);
        verify(actions, times(released)).resolveUncertainty(anyLong(), any(), any());
        verify(copies, times(released)).failUnstarted(1, id, false);
    }

    private FeedbackCheck allowed() {
        return new FeedbackCheck(
                FeedbackCheckStage.EGRESS,
                true,
                null,
                now,
                new FeedbackCheckFacts(0, 0, true, true, true, true, false, true, true, false));
    }

    private FeedbackCheck refused(FeedbackStopReason reason) {
        return new FeedbackCheck(
                FeedbackCheckStage.EGRESS,
                false,
                reason,
                now,
                new FeedbackCheckFacts(0, 0, true, true, false, true, false, true, true, false));
    }
}
