package de.tum.cit.aet.hephaestus.practices.feedback;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.core.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.integration.core.spi.CopyUpdateKind;
import de.tum.cit.aet.hephaestus.practices.feedback.command.CardCommandSettlement;
import de.tum.cit.aet.hephaestus.practices.metrics.PracticeMetrics;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackDecisionAction;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackDecisionInput;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackSendState;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/** {@code WITHDRAW} on the card (CARD-COMMANDS § 4.3, § 12). */
class CardCommandWithdrawIntegrationTest extends AbstractCardCommandIntegrationTest {

    @Autowired
    CircuitBreakerRegistry breakers;

    @Autowired
    MeterRegistry meters;

    @Autowired
    CardCommandSettlement settlement;

    @Test
    void shouldRetractEveryPostedCopyAndSettleDone() {
        var page = posted();
        var card = card(page);
        assertThat(card.path("copyState").asString()).isEqualTo("POSTED");
        assertThat(card.path("allowedCommands").get(0).asString()).isEqualTo("WITHDRAW");
        UUID operationId = UUID.randomUUID();
        double done = settled("done");

        var command = accepted(send(page, operationId, card.path("revision").asString(), "WITHDRAW"));

        assertThat(command.path("state").asString()).isEqualTo("PENDING");
        assertThat(command.path("operationId").asString()).isEqualTo(operationId.toString());
        assertThat(command.path("command").asString()).isEqualTo("WITHDRAW");
        var decision = decisions
                .findByWorkspaceIdAndFeedbackIdOrderByDecidedAtDescIdDesc(workspace.getId(), feedbackId)
                .getFirst();
        assertThat(decision.getAction()).isEqualTo(FeedbackDecisionAction.WITHDRAW);
        assertThat(decision.getActorAccountId()).isEqualTo(developerId);
        var open = card(page);
        assertThat(open.path("pendingCommand").path("operationId").asString()).isEqualTo(operationId.toString());
        assertThat(open.path("allowedCommands").isEmpty()).isTrue();

        due();
        sender.send(workspace.getId(), feedbackId);

        assertThat(children()).allSatisfy(copy -> assertThat(copy.getState()).isEqualTo(FeedbackCopyState.RETRACTED));
        var settled = command(page, operationId);
        assertThat(settled.path("state").asString()).isEqualTo("DONE");
        assertThat(settled.path("settledAt").isMissingNode()).isFalse();
        assertThat(settled.path("reason").isMissingNode()).isTrue();
        var after = card(page);
        assertThat(after.path("copyState").asString()).isEqualTo("WITHDRAWN");
        assertThat(after.path("withdrawnBy").asString()).isEqualTo("PERSON");
        assertThat(after.path("pendingCommand").isMissingNode()).isTrue();
        assertThat(settled("done")).isEqualTo(done + 1);
    }

    @Test
    void shouldWithdrawWhileTheModelBreakerIsOpen() {
        CircuitBreaker breaker = breakers.circuitBreaker("llm-connection-card-command");
        breaker.transitionToForcedOpenState();
        try {
            var page = posted();
            UUID operationId = UUID.randomUUID();

            accepted(send(page, operationId, card(page).path("revision").asString(), "WITHDRAW"));
            due();
            sender.send(workspace.getId(), feedbackId);

            assertThat(command(page, operationId).path("state").asString()).isEqualTo("DONE");
            assertThat(children())
                    .allSatisfy(copy -> assertThat(copy.getState()).isEqualTo(FeedbackCopyState.RETRACTED));
        } finally {
            breaker.transitionToClosedState();
        }
    }

    @Test
    void shouldReturnTheStoredCommandForARepeatedOperationId() {
        var page = posted();
        String revision = card(page).path("revision").asString();
        UUID operationId = UUID.randomUUID();
        var first = accepted(send(page, operationId, revision, "WITHDRAW"));
        long writes = writes();

        var again = accepted(send(page, operationId, revision, "WITHDRAW"));

        assertThat(again).isEqualTo(first);
        assertThat(writes()).isEqualTo(writes);
        due();
        sender.send(workspace.getId(), feedbackId);
        // Once settled, the same ID returns the settled command, not a new preview.
        var settled = accepted(send(page, operationId, revision, "WITHDRAW"));
        assertThat(settled.path("state").asString()).isEqualTo("DONE");
        assertThat(settled.path("confirmedAt")).isEqualTo(first.path("confirmedAt"));
    }

    @Test
    void shouldSettleRefusedWhenTheRetractionRanOutOfAttemptsAndAllowAWithdrawalAgain() {
        var page = posted();
        UUID operationId = UUID.randomUUID();
        double refused = settled("refused");
        accepted(send(page, operationId, card(page).path("revision").asString(), "WITHDRAW"));
        provider.retraction = CopyUpdateKind.TRANSIENT;

        for (int attempt = 0; attempt < 8; attempt++) {
            due();
            newSender().send(workspace.getId(), feedbackId);
        }

        var command = command(page, operationId);
        assertThat(command.path("state").asString()).isEqualTo("REFUSED");
        assertThat(command.path("reason").asString()).isEqualTo("attempt-limit");
        assertThat(children()).anySatisfy(copy -> assertThat(copy.getState()).isEqualTo(FeedbackCopyState.POSTED));
        assertThat(settled("refused")).isEqualTo(refused + 1);
        // The copy is still on the work, so the person can withdraw it again (G22).
        var card = card(page);
        assertThat(card.path("copyState").asString()).isEqualTo("POSTED");
        assertThat(card.path("allowedCommands").get(0).asString()).isEqualTo("WITHDRAW");
        provider.retraction = CopyUpdateKind.GONE;
        UUID again = UUID.randomUUID();
        double done = settled("done");

        accepted(send(page, again, card.path("revision").asString(), "WITHDRAW"));
        due();
        newSender().send(workspace.getId(), feedbackId);

        assertThat(command(page, again).path("state").asString()).isEqualTo("DONE");
        assertThat(children()).allSatisfy(copy -> assertThat(copy.getState()).isEqualTo(FeedbackCopyState.RETRACTED));
        assertThat(settled("done")).isEqualTo(done + 1);
        assertThat(command(page, operationId).path("reason").asString()).isEqualTo("attempt-limit");
    }

    /** Every card of the copy shows its open command, so each reads it and a repeat from each returns it (§ 2). */
    @Test
    void shouldReadAndRepeatTheCommandFromEveryCardOfTheCopy() {
        var page = posted();
        String revision = card(page).path("revision").asString();
        UUID operationId = UUID.randomUUID();
        var first = accepted(send(page, operationId, revision, "WITHDRAW"));
        var otherResult = page();
        var otherPractice = page();
        bind(feedback.findById(otherPractice).orElseThrow(), negativeResult());
        long writes = writes();

        for (UUID other : List.of(otherResult, otherPractice)) {
            assertThat(card(other).path("pendingCommand").path("operationId").asString())
                    .isEqualTo(operationId.toString());
            assertThat(command(other, operationId)).isEqualTo(first);
            assertThat(accepted(send(other, operationId, revision, "WITHDRAW"))).isEqualTo(first);
        }
        assertThat(writes()).isEqualTo(writes);
    }

    /**
     * A restore came while the person's retraction waited: the copy stays, for a reason the card shows (G24). It counts
     * as its own outcome, outside the alert on refusals.
     */
    @Test
    void shouldSettleRefusedRestoredWhenARestoreUndidTheWithdrawalFirst() {
        var page = posted();
        UUID operationId = UUID.randomUUID();
        double refused = settled("refused");
        double restored = settled("restored");
        accepted(send(page, operationId, card(page).path("revision").asString(), "WITHDRAW"));
        // The settlement reads that a restore undid the withdrawal, not who restored.
        store.decide(
                workspace.getId(),
                feedbackId,
                developerId,
                new FeedbackDecisionInput(FeedbackDecisionAction.RESTORE, null, "The guidance holds.", null));

        due();
        sender.send(workspace.getId(), feedbackId);

        var command = command(page, operationId);
        assertThat(command.path("state").asString()).isEqualTo("REFUSED");
        assertThat(command.path("reason").asString()).isEqualTo("restored");
        assertThat(children()).allSatisfy(copy -> assertThat(copy.getState()).isEqualTo(FeedbackCopyState.POSTED));
        assertThat(settled("restored")).isEqualTo(restored + 1);
        assertThat(settled("refused")).isEqualTo(refused);
    }

    /** A copy whose write is unknown may still be on the work, so the command is not done (G3, G24). */
    @Test
    void shouldSettleRefusedWhileACopyMayStillBeOnTheWork() {
        var page = posted();
        UUID operationId = UUID.randomUUID();
        accepted(send(page, operationId, card(page).path("revision").asString(), "WITHDRAW"));
        sendQueue.queue(current(), FeedbackSendAction.RETRACT, FeedbackSendState.DONE);
        var left = children();
        jdbc.update(
                "UPDATE feedback_copy SET state='RETRACTED' WHERE id=?",
                left.get(0).getId());
        jdbc.update(
                "UPDATE feedback_copy SET state='WRITE_STARTED' WHERE id=?",
                left.get(1).getId());

        end(ActionStopReason.COMPLETED, true);

        var command = command(page, operationId);
        assertThat(command.path("state").asString()).isEqualTo("REFUSED");
        assertThat(command.path("reason").asString()).isEqualTo("attempt-limit");
    }

    /** The retraction that the withdrawal queued has not run, so the end of another send leaves the command open. */
    @Test
    void shouldKeepTheCommandOpenWhileItsRetractionWaits() {
        var page = posted();
        UUID operationId = UUID.randomUUID();
        accepted(send(page, operationId, card(page).path("revision").asString(), "WITHDRAW"));

        end(ActionStopReason.COMPLETED, true);

        assertThat(command(page, operationId).path("state").asString()).isEqualTo("PENDING");
    }

    /** A rolled-back settlement counts nothing, and a repeated end of the send settles and counts once. */
    @Test
    void shouldSettleRefusedDeadlineOnceAndCountItAfterTheCommit() {
        var page = posted();
        UUID operationId = UUID.randomUUID();
        accepted(send(page, operationId, card(page).path("revision").asString(), "WITHDRAW"));
        sendQueue.queue(current(), FeedbackSendAction.RETRACT, FeedbackSendState.DONE);
        double refused = settled("refused");

        end(ActionStopReason.EXPIRED, false);

        assertThat(command(page, operationId).path("state").asString()).isEqualTo("PENDING");
        assertThat(settled("refused")).isEqualTo(refused);

        end(ActionStopReason.EXPIRED, true);
        end(ActionStopReason.EXPIRED, true);

        var command = command(page, operationId);
        assertThat(command.path("state").asString()).isEqualTo("REFUSED");
        assertThat(command.path("reason").asString()).isEqualTo("deadline");
        assertThat(settled("refused")).isEqualTo(refused + 1);
    }

    /** Ends the copy's send as its action store would, in the transaction that ends it. */
    private void end(ActionStopReason reason, boolean commit) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            settlement.ended(workspace.getId(), feedbackId, reason);
            if (!commit) status.setRollbackOnly();
        });
    }

    private double settled(String outcome) {
        return meters.counter(PracticeMetrics.CARD_COMMANDS, "command", "withdraw", "outcome", outcome)
                .count();
    }
}
