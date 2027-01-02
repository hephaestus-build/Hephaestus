package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.delivery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.commands.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionResult;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionState;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.context.commands.action.AgentActions;
import de.tum.cit.aet.hephaestus.context.commands.action.UncertaintyResolution;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyDisposition;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyForm;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyReceipt;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackCopy;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackCopyReadback;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackCopyRepository;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackOutcomes;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackSendQueue;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackStoreService;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackVisibilityService;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.delivery.CopyCorrectionTransactions.CorrectionAdmission;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.reviews.runs.FeedbackReviews;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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
            new FeedbackOutcomes(new SimpleMeterRegistry(), parents, mock(FeedbackReviews.class)),
            copies,
            actions,
            visibility,
            Clock.fixed(now, ZoneOffset.UTC),
            sendQueue,
            parents);
    final CopyCorrectionTransactions corrections =
            new CopyCorrectionTransactions(store, copies, actions, visibility, removals, parents);

    @BeforeEach
    void setup() {
        when(store.lock(1, id)).thenReturn(row);
        when(parents.developerOf(id, 1)).thenReturn(Optional.of(2L));
        when(removals.holdForAccount(2, Removals.AccountWrite.CONTENT)).thenReturn(true);
        when(actions.holds(owner)).thenReturn(true);
    }

    /** A claimed post of the feedback; only {@link #owner} still holds its lease. */
    ActionAttempt attempt(long epoch) {
        return new ActionAttempt(
                UUID.randomUUID(),
                1L,
                FeedbackSendAdapter.KIND,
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
    }

    @Test
    void shouldWithholdAtTheClaimWhatAnEarlierReleasePlannedAndNeverWrote() {
        claimed(FeedbackCopy.builder().state(FeedbackCopyState.PLANNED));

        transactions.claim(1, id, expired);
        verify(store, never()).withhold(any(), any());

        transactions.claim(1, id, owner);
        verify(store).withhold(row, FeedbackStopReason.DEADLINE_PASSED);
    }

    @Test
    void shouldKeepAnUncertainCommentUncertainWhenItsPlannedSiblingIsWithheld() {
        claimed(
                FeedbackCopy.builder().state(FeedbackCopyState.WRITE_STARTED).writeStartedAt(now),
                FeedbackCopy.builder().state(FeedbackCopyState.PLANNED));

        transactions.claim(1, id, owner);

        verify(copies).withholdPlanned(1, id, FeedbackStopReason.DELIVERY_UNCONFIRMED.name());
        verify(store, never()).withhold(any(), any());
    }

    /** Withheld would say that Hephaestus never sent it. */
    @Test
    void shouldFailACommentThatAnEarlierReleasePlannedAgainAfterNoReadFoundIt() {
        claimed(FeedbackCopy.builder()
                .state(FeedbackCopyState.PLANNED)
                .readback(FeedbackCopyReadback.ABSENT)
                .writeStartedAt(now));

        transactions.claim(1, id, owner);

        verify(copies).failUnstarted(1, id, false);
        verify(store, never()).withhold(any(), any());
    }

    private void claimed(FeedbackCopy.FeedbackCopyBuilder... planned) {
        when(parents.lockByIdAndWorkspaceId(id, 1)).thenReturn(Optional.of(row));
        when(copies.lockByFeedbackId(1, id))
                .thenReturn(Arrays.stream(planned)
                        .map(copy -> copy.id(UUID.randomUUID())
                                .feedbackId(id)
                                .workspaceId(1)
                                .build())
                        .toList());
    }

    @Test
    void shouldEndASendThatALaterOneOvertook() {
        when(sendQueue.overtaken(1, owner)).thenReturn(true);

        assertThat(transactions.finish(1, id, owner))
                .isEqualTo(new ActionResult.Cancelled(ActionStopReason.SUPERSEDED));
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
    void shouldWithholdACorrectionWhenItCannotHoldTheRecipient() {
        when(removals.holdForAccount(2, Removals.AccountWrite.CONTENT)).thenReturn(false);
        assertThat(corrections.admitCorrection(1, id, owner, copyId)).isEqualTo(CorrectionAdmission.STOPPED);
        verify(store).withhold(row, FeedbackStopReason.PERSON_SUPPRESSED);
    }

    @Test
    void shouldAdmitACorrectionOnlyForTheCurrentLeaseHolder() {
        when(removals.holdForAccount(2, Removals.AccountWrite.CONTENT)).thenReturn(true);
        when(visibility.withdrawn(1, id)).thenReturn(true);
        var posted = mock(FeedbackCopy.class);
        when(posted.getState()).thenReturn(FeedbackCopyState.POSTED);
        when(copies.findByIdAndWorkspaceId(copyId, 1)).thenReturn(Optional.of(posted));
        assertThat(corrections.admitCorrection(1, id, owner, copyId)).isEqualTo(CorrectionAdmission.ADMITTED);
        assertThat(corrections.admitCorrection(1, id, expired, copyId)).isEqualTo(CorrectionAdmission.STOPPED);
        verify(store, never()).withhold(any(), any());
    }

    @Test
    void shouldAdmitARemovalWhateverTheAccessIsNow() {
        when(visibility.withdrawn(1, id)).thenReturn(true);
        var posted = mock(FeedbackCopy.class);
        when(posted.getState()).thenReturn(FeedbackCopyState.POSTED);
        when(copies.findByIdAndWorkspaceId(copyId, 1)).thenReturn(Optional.of(posted));
        assertThat(corrections.admitCorrection(1, id, owner, copyId)).isEqualTo(CorrectionAdmission.ADMITTED);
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
}
