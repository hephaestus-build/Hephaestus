package de.tum.cit.aet.hephaestus.mentor.feedback;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.delivery.spi.CopyUpdateKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendState;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.node.ObjectNode;

/**
 * A withdrawal or a restore that an earlier release queued, and whose send still waits when this release starts. The send
 * ends, and the card then says what became of the comments.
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
    void shouldKeepCommentsOffTheWorkWhenAnEarlierRestoreStillWaited() {
        provider.retraction = CopyUpdateKind.EDITED;
        var page = posted();
        withdraw();
        run();
        restore();
        assertThat(card(page).path("copyState").asString()).isEqualTo("WITHDRAWN");

        run();

        assertThat(children()).allSatisfy(copy -> assertThat(copy.getState()).isEqualTo(FeedbackCopyState.RETRACTED));
        assertThat(provider.summaryCreates).isOne();
        assertThat(provider.updates).isOne();
        assertThat(card(page).path("copyState").asString()).isEqualTo("WITHDRAWN");
    }

    @Test
    void shouldLeaveAnEarlierReleaseDeferredSendQuietOnTheCard() {
        prepare(false);
        UUID page = page();
        long ws = workspace.getId();
        UUID mark = mark(supportingResult.getId());
        var composition = (ObjectNode) current().getComposition().deepCopy();
        composition.put("markRestorationAwaitingWork", true);
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            feedback.updateComposition(ws, feedbackId, composition);
            jdbc.update(
                    "UPDATE feedback SET stop_reason = 'ITEM_NOT_VISIBLE' WHERE workspace_id=? AND id=?",
                    ws,
                    feedbackId);
            sendQueue.queue(current(), FeedbackSendAction.POST, FeedbackSendState.DONE);
        });
        remove(mark);

        run();

        assertThat(card(page).path("copyState").asString()).isEqualTo("NONE");
        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.WITHHELD);
        assertThat(provider.summaryCreates).isZero();
    }
}
