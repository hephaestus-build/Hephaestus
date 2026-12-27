package de.tum.cit.aet.hephaestus.mentor.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;

import de.tum.cit.aet.hephaestus.delivery.spi.CopyUpdateKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheck;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheckFacts;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheckStage;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/**
 * A withdrawal or a restore that an earlier release queued, and whose send still waits when this release starts. The send
 * goes on as it was queued, and the card then says what became of the comments.
 */
class EarlierWithdrawalIntegrationTest extends AbstractFeedbackCardIntegrationTest {

    @Test
    void shouldFinishAWithdrawalThatStillWaitedAndKeepTheFeedbackWithdrawn() {
        var page = posted();
        withdraw();
        assertThat(card(page).path("copyState").asString()).isEqualTo("POSTED");

        run();

        assertThat(provider.physical.values()).containsExactly("This feedback was withdrawn.");
        assertThat(children()).allSatisfy(copy -> assertThat(copy.getState()).isEqualTo(FeedbackCopyState.RETRACTED));
        assertThat(card(page).path("copyState").asString()).isEqualTo("WITHDRAWN");
    }

    @Test
    void shouldPutTheSameCommentsBackWhenARestoreStillWaited() {
        provider.retraction = CopyUpdateKind.EDITED;
        var page = posted();
        withdraw();
        run();
        restore();
        assertThat(card(page).path("copyState").asString()).isEqualTo("POSTING");

        run();

        assertThat(children()).allSatisfy(copy -> assertThat(copy.getState()).isEqualTo(FeedbackCopyState.POSTED));
        assertThat(provider.summaryCreates).isOne();
        assertThat(card(page).path("copyState").asString()).isEqualTo("POSTED");
    }

    /**
     * The words of a restore without an answer can be on the work, so its send tries until its last attempt. Nothing
     * asks again after that, so the card then says that the comments stay withdrawn.
     */
    @Test
    void shouldSayWithdrawnAgainWhenARestoreThatStillWaitedCannotFinish() {
        provider.retraction = CopyUpdateKind.EDITED;
        var page = posted();
        withdraw();
        run();
        restore();
        // An attempt of the earlier release got no answer. Silent Mode then stops the next one.
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE comment_placement SET readback='TRANSIENT', last_error='No answer'"
                                + " WHERE workspace_id=? AND owner_id=?",
                        workspace.getId(),
                        feedbackId);
        doReturn(new FeedbackCheck(
                        FeedbackCheckStage.EGRESS,
                        false,
                        FeedbackStopReason.INSTANCE_SILENCED,
                        Instant.now(),
                        new FeedbackCheckFacts(0, 0, true, true, true, false, false, true, true, false)))
                .when(gate)
                .evaluate(any(), eq(FeedbackCheckStage.EGRESS));

        for (int attempt = 1; attempt < FeedbackSendQueue.MAX_ATTEMPTS; attempt++) {
            run();
            assertThat(card(page).path("copyState").asString()).isEqualTo("POSTING");
        }
        run();

        assertThat(children()).allSatisfy(copy -> {
            assertThat(copy.getState()).isEqualTo(FeedbackCopyState.RETRACTED);
            assertThat(copy.getStopReason()).isEqualTo(FeedbackStopReason.INSTANCE_SILENCED);
            assertThat(copy.getReadback()).isEqualTo(FeedbackCopyReadback.TRANSIENT);
            assertThat(copy.getLastError()).isEqualTo("No answer");
        });
        assertThat(card(page).path("copyState").asString()).isEqualTo("WITHDRAWN");
    }
}
