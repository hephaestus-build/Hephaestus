package de.tum.cit.aet.hephaestus.mentor.feedback.command;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.delivery.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackDecisionAction;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendState;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopy;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopyRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackSendQueue;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackVisibilityService;
import de.tum.cit.aet.hephaestus.mentor.feedback.metrics.FeedbackMetrics;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheckStage;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Settles the open command of a copy when the send it queued ends. It runs in the transaction that ends the send,
 * under the feedback lock, so it reads the copies that the send left.
 */
@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
public class CardCommandSettlement {

    /** The outcome of a withdrawal that a restore undid: the person's own choice, not a failure to alert on. */
    private static final String RESTORED = "restored";

    private final CardCommandRepository commands;
    private final FeedbackRepository feedback;
    private final OwnerScope owners;
    private final FeedbackCopyRepository copies;
    private final FeedbackSendQueue sends;
    private final FeedbackVisibilityService visibility;
    private final Clock clock;
    private final MeterRegistry registry;

    /** Registers each outcome of each command that a card can allow at zero, so the first count has a sample before it. */
    public CardCommandSettlement(
            CardCommandRepository commands,
            FeedbackRepository feedback,
            OwnerScope owners,
            FeedbackCopyRepository copies,
            FeedbackSendQueue sends,
            FeedbackVisibilityService visibility,
            Clock clock,
            MeterRegistry registry) {
        this.commands = commands;
        this.feedback = feedback;
        this.owners = owners;
        this.copies = copies;
        this.sends = sends;
        this.visibility = visibility;
        this.clock = clock;
        this.registry = registry;
        for (String outcome : new String[] {"done", "refused", RESTORED}) counter(CardCommandKind.WITHDRAW, outcome);
        for (String outcome : new String[] {"done", "refused"}) counter(CardCommandKind.POST_EXACT, outcome);
    }

    /** A follow-up send of the copy keeps the command open until it ends too. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void ended(long workspaceId, UUID copyFeedbackId, ActionStopReason reason) {
        // The send action supplies the stored workspace, including on a restore.
        owners.ofWorkspaceJob(workspaceId);
        var open = commands.findPending(workspaceId, copyFeedbackId);
        if (open.isEmpty()) return;
        if (sends.current(workspaceId, copyFeedbackId)
                .filter(send -> send.getState() != FeedbackSendState.DONE)
                .isPresent()) return;
        var command = open.get();
        var own = copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspaceId, copyFeedbackId);
        boolean restore = restore(command);
        boolean done = command.getCommand() == CardCommandKind.WITHDRAW
                // Done once every copy is confirmed off the work. A copy whose write or restore is unknown may be on
                // it (G3).
                ? own.stream()
                        .noneMatch(copy -> copy.getState() == FeedbackCopyState.POSTED
                                || copy.getState() == FeedbackCopyState.WRITE_STARTED
                                || copy.restoreUnconfirmed())
                : posted(workspaceId, copyFeedbackId, own, restore);
        var state = done ? CardCommandState.DONE : CardCommandState.REFUSED;
        @Nullable CardCommandRefusal refusal = done ? null : refusal(command, reason, restore);
        int settled = commands.settle(
                workspaceId,
                command.getOperationId(),
                state.name(),
                refusal == null ? null : refusal.name(),
                clock.instant());
        // A retried end of the send settles nothing more, and a rolled-back one counts nothing.
        String outcome =
                refusal == CardCommandRefusal.RESTORED ? RESTORED : state.name().toLowerCase(Locale.ROOT);
        if (settled == 1) TransactionCallbacks.afterCommit(counter(command.getCommand(), outcome)::increment);
    }

    /**
     * Whether a {@code POST_EXACT} restores the person's withdrawal: the person's own {@code RESTORE} decision came with
     * the confirmation. From {@code DEADLINE_PASSED} it records no decision, and an admin's restore while the post waits
     * does not make it one.
     */
    private boolean restore(CardCommand command) {
        long workspaceId = command.getWorkspaceId();
        UUID copyFeedbackId = command.getCopyFeedbackId();
        return command.getCommand() == CardCommandKind.POST_EXACT
                && feedback.lockByIdAndWorkspaceId(copyFeedbackId, workspaceId)
                        .flatMap(row -> visibility.lastBy(
                                workspaceId,
                                copyFeedbackId,
                                row.getDeveloperId(),
                                Set.of(FeedbackDecisionAction.RESTORE)))
                        .filter(decision -> !decision.getDecidedAt().isBefore(command.getConfirmedAt()))
                        .isPresent();
    }

    /**
     * {@code POST_EXACT} is done once each copy that it acts on is on the work (G26). A copy on a result marked
     * incorrect, or that the person asked to remove, stays off it, and a copy written with an unknown result is not on it (G3). A restore acts only on the
     * retracted copies, so a copy that never reached the work does not count. A post acts on the planned copies.
     */
    private boolean posted(long workspaceId, UUID copyFeedbackId, List<FeedbackCopy> own, boolean restore) {
        var removed = copies.copyIdsToRemove(workspaceId, copyFeedbackId);
        return own.stream().anyMatch(copy -> copy.getState() == FeedbackCopyState.POSTED)
                && own.stream()
                        .noneMatch(copy -> copy.getState() == FeedbackCopyState.WRITE_STARTED
                                || (copy.getState() == FeedbackCopyState.RETRACTED && !removed.contains(copy.getId()))
                                || (!restore
                                        && (copy.getState() == FeedbackCopyState.PLANNED
                                                || copy.getState() == FeedbackCopyState.FAILED)));
    }

    /** Why the command did not take effect (G24 and G26). */
    private CardCommandRefusal refusal(CardCommand command, ActionStopReason reason, boolean restore) {
        long workspaceId = command.getWorkspaceId();
        UUID copyFeedbackId = command.getCopyFeedbackId();
        // The card shows the restore of a withdrawn copy, so the withdrawal's reason may name it.
        if (command.getCommand() == CardCommandKind.WITHDRAW && !visibility.withdrawn(workspaceId, copyFeedbackId))
            return CardCommandRefusal.RESTORED;
        if (reason == ActionStopReason.EXPIRED) return CardCommandRefusal.DEADLINE;
        if (command.getCommand() == CardCommandKind.POST_EXACT && movedOn(command, restore))
            return CardCommandRefusal.WORK_MOVED_ON;
        return CardCommandRefusal.ATTEMPT_LIMIT;
    }

    /**
     * Whether the work moved on after the confirmation. A first write that the policy refuses withholds the feedback
     * with its reason. The post set the feedback {@code READY} at the confirmation, so that withholding came after
     * it. A restore that the policy refuses records only the check, and the copies stay retracted.
     */
    private boolean movedOn(CardCommand command, boolean restore) {
        var row = feedback.lockByIdAndWorkspaceId(command.getCopyFeedbackId(), command.getWorkspaceId());
        if (row.isEmpty()) return false;
        if (!restore
                && row.get().getState() == FeedbackState.WITHHELD
                && FeedbackStopReason.WORK_MOVED_ON.contains(row.get().getStopReason())) return true;
        var egress = row.get().getChecks().get(FeedbackCheckStage.EGRESS);
        return egress != null
                && egress.checks().stream()
                        .anyMatch(check -> !check.allowed()
                                && !check.checkedAt().isBefore(command.getConfirmedAt())
                                && FeedbackStopReason.WORK_MOVED_ON.contains(check.reason()));
    }

    private Counter counter(CardCommandKind command, String outcome) {
        return registry.counter(
                FeedbackMetrics.CARD_COMMANDS, "command", command.name().toLowerCase(Locale.ROOT), "outcome", outcome);
    }
}
