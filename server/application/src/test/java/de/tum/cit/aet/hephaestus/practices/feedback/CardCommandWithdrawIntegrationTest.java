package de.tum.cit.aet.hephaestus.practices.feedback;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.integration.core.spi.CopyUpdateKind;
import de.tum.cit.aet.hephaestus.practices.metrics.PracticeMetrics;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackDecisionAction;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** {@code WITHDRAW} on the card (CARD-COMMANDS § 4.3, § 12). */
class CardCommandWithdrawIntegrationTest extends AbstractCardCommandIntegrationTest {

    @Autowired
    CircuitBreakerRegistry breakers;

    @Autowired
    MeterRegistry meters;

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
    void shouldSettleRefusedWhenTheRetractionRanOutOfAttempts() {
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
        // The copy is still on the work; the person's withdrawal holds, so the card offers nothing.
        var card = card(page);
        assertThat(card.path("copyState").asString()).isEqualTo("POSTED");
        assertThat(card.path("allowedCommands").isEmpty()).isTrue();
    }

    private double settled(String outcome) {
        return meters.counter(PracticeMetrics.CARD_COMMANDS, "command", "withdraw", "outcome", outcome)
                .count();
    }
}
