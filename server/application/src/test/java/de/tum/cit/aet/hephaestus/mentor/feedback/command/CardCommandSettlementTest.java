package de.tum.cit.aet.hephaestus.mentor.feedback.command;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.delivery.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackDecisionAction;
import de.tum.cit.aet.hephaestus.mentor.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopy;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopyRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackSendQueue;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackVisibilityService;
import de.tum.cit.aet.hephaestus.mentor.feedback.decision.FeedbackDecision;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheck;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheckFacts;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheckStage;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackChecks;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** What {@code POST_EXACT} came to, from the rows that its send left (G26). The send has ended in each case. */
@Tag("unit")
class CardCommandSettlementTest {
    private static final long WORKSPACE = 1;
    private static final long PERSON = 2;
    private static final Instant CONFIRMED = Instant.parse("2026-12-06T10:00:00Z");
    private static final Set<FeedbackDecisionAction> RESTORE = Set.of(FeedbackDecisionAction.RESTORE);

    private final CardCommandRepository commands = mock(CardCommandRepository.class);
    private final FeedbackRepository feedback = mock(FeedbackRepository.class);
    private final FeedbackCopyRepository copies = mock(FeedbackCopyRepository.class);
    private final FeedbackSendQueue sends = mock(FeedbackSendQueue.class);
    private final FeedbackVisibilityService visibility = mock(FeedbackVisibilityService.class);
    private final CardCommandSettlement settlement = new CardCommandSettlement(
            commands,
            feedback,
            mock(OwnerScope.class),
            copies,
            sends,
            visibility,
            Clock.systemUTC(),
            new SimpleMeterRegistry());
    private final UUID copyFeedback = UUID.randomUUID();
    private final UUID operation = UUID.randomUUID();

    @BeforeEach
    void confirmAPost() {
        when(commands.findPending(WORKSPACE, copyFeedback))
                .thenReturn(Optional.of(CardCommand.builder()
                        .operationId(operation)
                        .workspaceId(WORKSPACE)
                        .feedbackId(UUID.randomUUID())
                        .copyFeedbackId(copyFeedback)
                        .command(CardCommandKind.POST_EXACT)
                        .state(CardCommandState.PENDING)
                        .confirmedAt(CONFIRMED)
                        .build()));
        when(sends.current(WORKSPACE, copyFeedback)).thenReturn(Optional.empty());
        when(commands.settle(anyLong(), any(), any(), any(), any())).thenReturn(1);
        when(visibility.lastBy(WORKSPACE, copyFeedback, PERSON, RESTORE)).thenReturn(Optional.empty());
        row(FeedbackState.DELIVERED, null, Map.of());
    }

    /** The work moved on after the confirmation, so its first write is refused, and the row takes that reason. */
    @ParameterizedTest
    @EnumSource(
            value = FeedbackStopReason.class,
            names = {
                "ITEM_GONE",
                "ITEM_CLOSED",
                "ITEM_MERGED",
                "ITEM_STATE_INELIGIBLE",
                "ISSUE_SNAPSHOT_CHANGED",
                "REVIEWED_VERSION_CHANGED",
                "SOURCE_BRANCH_MISSING"
            })
    void shouldSayThatTheWorkMovedOnForEachReasonOfTheWork(FeedbackStopReason reason) {
        row(FeedbackState.WITHHELD, reason, Map.of());
        copies(FeedbackCopyState.WITHHELD);

        assertRefused(CardCommandRefusal.WORK_MOVED_ON);
    }

    @Test
    void shouldNotSayThatTheWorkMovedOnForAnotherReason() {
        row(FeedbackState.WITHHELD, FeedbackStopReason.WORKSPACE_DELIVERY_PAUSED, Map.of());
        copies(FeedbackCopyState.WITHHELD);

        assertRefused(CardCommandRefusal.ATTEMPT_LIMIT);
    }

    /** A refusal of the policy before the confirmation does not say that the work moved on after it. */
    @Test
    void shouldNameTheMovedWorkOfARestoreOnlyForARefusalAfterTheConfirmation() {
        restored(CONFIRMED);
        copies(FeedbackCopyState.RETRACTED);
        row(FeedbackState.DELIVERED, null, refusedAt(CONFIRMED.minusSeconds(1)));
        assertRefused(CardCommandRefusal.ATTEMPT_LIMIT);

        row(FeedbackState.DELIVERED, null, refusedAt(CONFIRMED));
        assertRefused(CardCommandRefusal.WORK_MOVED_ON);
    }

    /** A restore leaves the feedback's own state as it was, so a withholding there came before the confirmation. */
    @Test
    void shouldNotTakeAnEarlierWithholdingForTheMovedWorkOfARestore() {
        restored(CONFIRMED);
        copies(FeedbackCopyState.RETRACTED);
        row(FeedbackState.WITHHELD, FeedbackStopReason.ITEM_CLOSED, Map.of());

        assertRefused(CardCommandRefusal.ATTEMPT_LIMIT);
    }

    /** A restore acts only on the copies that reached the work, so a note that never did leaves it done. */
    @Test
    void shouldCountACopyThatNeverReachedTheWorkForAPostAndNotForARestore() {
        copies(FeedbackCopyState.POSTED, FeedbackCopyState.FAILED);
        assertRefused(CardCommandRefusal.ATTEMPT_LIMIT);
        copies(FeedbackCopyState.POSTED, FeedbackCopyState.PLANNED);
        assertRefused(CardCommandRefusal.ATTEMPT_LIMIT);

        restored(CONFIRMED.minusSeconds(1));
        copies(FeedbackCopyState.POSTED, FeedbackCopyState.FAILED);
        assertRefused(CardCommandRefusal.ATTEMPT_LIMIT);

        restored(CONFIRMED);
        assertDone();
    }

    /** A copy that the restore left retracted, here one that the provider no longer has, refuses it. */
    @Test
    void shouldRefuseARestoreThatLeavesACopyRetractedUnlessAMarkHoldsIt() {
        restored(CONFIRMED);
        var left = copies(FeedbackCopyState.POSTED, FeedbackCopyState.RETRACTED);
        assertRefused(CardCommandRefusal.ATTEMPT_LIMIT);

        when(copies.incorrectCopyIds(WORKSPACE, copyFeedback))
                .thenReturn(Set.of(left.get(1).getId()));
        assertDone();
    }

    private void assertDone() {
        settlement.ended(WORKSPACE, copyFeedback, ActionStopReason.COMPLETED);
        verify(commands).settle(eq(WORKSPACE), eq(operation), eq("DONE"), isNull(), any());
    }

    private void assertRefused(CardCommandRefusal refusal) {
        clearInvocations(commands);
        settlement.ended(WORKSPACE, copyFeedback, ActionStopReason.COMPLETED);
        verify(commands).settle(eq(WORKSPACE), eq(operation), eq("REFUSED"), eq(refusal.name()), any());
    }

    private void row(
            FeedbackState state, @Nullable FeedbackStopReason reason, Map<FeedbackCheckStage, FeedbackChecks> checks) {
        when(feedback.lockByIdAndWorkspaceId(copyFeedback, WORKSPACE))
                .thenReturn(Optional.of(Feedback.builder()
                        .id(copyFeedback)
                        .workspaceId(WORKSPACE)
                        .developerId(PERSON)
                        .state(state)
                        .stopReason(reason)
                        .checks(checks)
                        .build()));
    }

    private static Map<FeedbackCheckStage, FeedbackChecks> refusedAt(Instant checkedAt) {
        var facts = new FeedbackCheckFacts(0, 0, true, true, true, true, false, true, true, false);
        var check =
                new FeedbackCheck(FeedbackCheckStage.EGRESS, false, FeedbackStopReason.ITEM_CLOSED, checkedAt, facts);
        return Map.of(FeedbackCheckStage.EGRESS, new FeedbackChecks(List.of(check), checkedAt));
    }

    /** The person's own restore decision, made at {@code decidedAt}. */
    private void restored(Instant decidedAt) {
        when(visibility.lastBy(WORKSPACE, copyFeedback, PERSON, RESTORE))
                .thenReturn(Optional.of(FeedbackDecision.builder()
                        .id(UUID.randomUUID())
                        .workspaceId(WORKSPACE)
                        .feedbackId(copyFeedback)
                        .action(FeedbackDecisionAction.RESTORE)
                        .actorAccountId(PERSON)
                        .decidedAt(decidedAt)
                        .build()));
    }

    /** The copies that the send left, the summary first. */
    private List<FeedbackCopy> copies(FeedbackCopyState... states) {
        var left = IntStream.range(0, states.length)
                .mapToObj(position -> FeedbackCopy.builder()
                        .id(UUID.randomUUID())
                        .workspaceId(WORKSPACE)
                        .feedbackId(copyFeedback)
                        .kind(position == 0 ? FeedbackCopyKind.SUMMARY : FeedbackCopyKind.LINE_NOTE)
                        .position(position)
                        .state(states[position])
                        .build())
                .toList();
        when(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(WORKSPACE, copyFeedback))
                .thenReturn(left);
        return left;
    }
}
