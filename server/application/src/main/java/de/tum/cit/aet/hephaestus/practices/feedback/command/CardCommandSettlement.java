package de.tum.cit.aet.hephaestus.practices.feedback.command;

import de.tum.cit.aet.hephaestus.core.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.feedback.FeedbackCopyRepository;
import de.tum.cit.aet.hephaestus.practices.feedback.FeedbackSendQueue;
import de.tum.cit.aet.hephaestus.practices.metrics.PracticeMetrics;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackSendState;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.util.Locale;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Settles the open command of a copy when the send it queued ends. It runs in the transaction that ends the send,
 * under the feedback lock, so it reads the copies that the send left.
 */
@Component
@ConditionalOnServerRole
public class CardCommandSettlement {

    private final CardCommandRepository commands;
    private final FeedbackCopyRepository copies;
    private final FeedbackSendQueue sends;
    private final Clock clock;
    private final MeterRegistry registry;

    /** Registers each outcome of each command that a card can allow at zero, so the first count has a sample before it. */
    public CardCommandSettlement(
            CardCommandRepository commands,
            FeedbackCopyRepository copies,
            FeedbackSendQueue sends,
            Clock clock,
            MeterRegistry registry) {
        this.commands = commands;
        this.copies = copies;
        this.sends = sends;
        this.clock = clock;
        this.registry = registry;
        for (CardCommandState outcome : new CardCommandState[] {CardCommandState.DONE, CardCommandState.REFUSED})
            counter(CardCommandKind.WITHDRAW, outcome);
    }

    /** A follow-up send of the copy keeps the command open until it ends too. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void ended(long workspaceId, UUID copyFeedbackId, ActionStopReason reason) {
        var open = commands.findPending(workspaceId, copyFeedbackId);
        if (open.isEmpty()) return;
        if (sends.current(workspaceId, copyFeedbackId)
                .filter(send -> send.getState() != FeedbackSendState.DONE)
                .isPresent()) return;
        var command = open.get();
        // WITHDRAW is done once no copy is on the work.
        boolean done = copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspaceId, copyFeedbackId).stream()
                .noneMatch(copy -> copy.getState() == FeedbackCopyState.POSTED);
        var state = done ? CardCommandState.DONE : CardCommandState.REFUSED;
        CardCommandRefusal refusal = done
                ? null
                : reason == ActionStopReason.EXPIRED ? CardCommandRefusal.DEADLINE : CardCommandRefusal.ATTEMPT_LIMIT;
        commands.settle(
                workspaceId,
                command.getOperationId(),
                state.name(),
                refusal == null ? null : refusal.name(),
                clock.instant());
        counter(command.getCommand(), state).increment();
    }

    private Counter counter(CardCommandKind command, CardCommandState outcome) {
        return registry.counter(
                PracticeMetrics.CARD_COMMANDS,
                "command",
                command.name().toLowerCase(Locale.ROOT),
                "outcome",
                outcome.name().toLowerCase(Locale.ROOT));
    }
}
