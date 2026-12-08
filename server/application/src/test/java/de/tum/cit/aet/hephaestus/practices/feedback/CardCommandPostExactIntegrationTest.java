package de.tum.cit.aet.hephaestus.practices.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.doAnswer;

import de.tum.cit.aet.hephaestus.core.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.practices.metrics.PracticeMetrics;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackCheck;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackCheckFacts;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.practices.spi.OnWorkCopyDeadline;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** {@code POST_EXACT} on the card (CARD-COMMANDS § 4.3, § 12); {@code CardCommandReverseIntegrationTest} restores. */
class CardCommandPostExactIntegrationTest extends AbstractCardCommandIntegrationTest {

    @Autowired
    MeterRegistry meters;

    /** The confirmation takes the place of the seal's deadline, and the composed words post unchanged (ADR 0122). */
    @Test
    void shouldPostTheMissedWordsUnchangedByTheConfirmationsDeadlineAndSettleDone() {
        var page = missed();
        var card = card(page);
        assertThat(card.path("copyState").asString()).isEqualTo("DEADLINE_PASSED");
        assertThat(card.path("allowedCommands").get(0).asString()).isEqualTo("POST_EXACT");
        UUID operationId = UUID.randomUUID();
        double done = count("done");

        var command = accepted(send(page, operationId, card.path("revision").asString(), "POST_EXACT"));

        assertThat(command.path("state").asString()).isEqualTo("PENDING");
        assertThat(command.path("command").asString()).isEqualTo("POST_EXACT");
        Instant confirmedAt = Instant.parse(command.path("confirmedAt").asString());
        var staged = card(page);
        assertThat(staged.path("copyState").asString()).isEqualTo("STAGED");
        assertThat(Instant.parse(staged.path("deadlineAt").asString()))
                .isEqualTo(confirmedAt.plus(OnWorkCopyDeadline.AFTER_SEAL));
        assertThat(staged.path("pendingCommand").path("operationId").asString()).isEqualTo(operationId.toString());

        run();

        assertThat(children()).allSatisfy(copy -> assertThat(copy.getState()).isEqualTo(FeedbackCopyState.POSTED));
        assertThat(provider.physical)
                .containsEntry(
                        FeedbackIds.copy(feedbackId, FeedbackCopyKind.SUMMARY, 0), "Add a focused regression test.")
                .containsEntry(FeedbackIds.copy(feedbackId, FeedbackCopyKind.LINE_NOTE, 1), "Cover the failure case.");
        var settled = command(page, operationId);
        assertThat(settled.path("state").asString()).isEqualTo("DONE");
        assertThat(settled.path("reason").isMissingNode()).isTrue();
        assertThat(card(page).path("copyState").asString()).isEqualTo("POSTED");
        assertThat(count("done")).isEqualTo(done + 1);
    }

    /** A send that misses the confirmation's deadline withholds the copy again, and the card shows it as before. */
    @Test
    void shouldSettleRefusedDeadlineWhenTheSendMissesTheConfirmationsDeadline() {
        var page = missed();
        UUID operationId = UUID.randomUUID();
        double refused = count("refused");
        accepted(send(page, operationId, card(page).path("revision").asString(), "POST_EXACT"));
        jdbc.update("UPDATE agent_action SET expires_at = now() - interval '1 second' WHERE id = ?", newestSend());

        ActionTestSupport.endStale(context, newestSend());

        var command = command(page, operationId);
        assertThat(command.path("state").asString()).isEqualTo("REFUSED");
        assertThat(command.path("reason").asString()).isEqualTo("deadline");
        assertThat(children()).allSatisfy(copy -> {
            assertThat(copy.getState()).isEqualTo(FeedbackCopyState.WITHHELD);
            assertThat(copy.getStopReason()).isEqualTo(FeedbackStopReason.DEADLINE_PASSED);
        });
        assertThat(provider.summaryCreates).isZero();
        var card = card(page);
        assertThat(card.path("copyState").asString()).isEqualTo("DEADLINE_PASSED");
        assertThat(card.path("allowedCommands").get(0).asString()).isEqualTo("POST_EXACT");
        assertThat(count("refused")).isEqualTo(refused + 1);
    }

    /** The work closed after the confirmation, so its first write is refused (G26). */
    @Test
    void shouldSettleRefusedWorkMovedOnWhenTheWorkClosedBeforeTheFirstWrite() {
        var page = missed();
        UUID operationId = UUID.randomUUID();
        accepted(send(page, operationId, card(page).path("revision").asString(), "POST_EXACT"));
        refuse(FeedbackStopReason.ITEM_CLOSED);

        run();

        var command = command(page, operationId);
        assertThat(command.path("state").asString()).isEqualTo("REFUSED");
        assertThat(command.path("reason").asString()).isEqualTo("work-moved-on");
        assertThat(children()).noneSatisfy(copy -> assertThat(copy.getState()).isEqualTo(FeedbackCopyState.POSTED));
        assertThat(provider.summaryCreates).isZero();
    }

    /** A restore that the merged work refuses leaves the copies retracted, and the withdrawal stands (G15, G26). */
    @Test
    void shouldSettleRefusedWorkMovedOnWhenTheWorkMergedBeforeTheRestore() {
        var page = withdrawn();
        UUID operationId = UUID.randomUUID();
        accepted(send(page, operationId, card(page).path("revision").asString(), "POST_EXACT"));
        refuse(FeedbackStopReason.ITEM_MERGED);

        run();

        var command = command(page, operationId);
        assertThat(command.path("state").asString()).isEqualTo("REFUSED");
        assertThat(command.path("reason").asString()).isEqualTo("work-moved-on");
        assertThat(children()).allSatisfy(copy -> assertThat(copy.getState()).isEqualTo(FeedbackCopyState.RETRACTED));
        var card = card(page);
        assertThat(card.path("copyState").asString()).isEqualTo("WITHDRAWN");
        assertThat(card.path("withdrawnBy").asString()).isEqualTo("PERSON");
    }

    /** From now on, every check of the delivery policy refuses for {@code reason}. */
    private void refuse(FeedbackStopReason reason) {
        // doAnswer, since when(…) would call the stub that it replaces.
        doAnswer(call -> new FeedbackCheck(
                        call.getArgument(1),
                        false,
                        reason,
                        Instant.now(),
                        new FeedbackCheckFacts(0, 0, true, true, true, true, false, true, true, false)))
                .when(gate)
                .evaluate(any(), any(), anyBoolean());
    }

    private double count(String outcome) {
        return meters.counter(PracticeMetrics.CARD_COMMANDS, "command", "post_exact", "outcome", outcome)
                .count();
    }
}
