package de.tum.cit.aet.hephaestus.mentor.practices.feedback;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.core.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.delivery.practices.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.delivery.practices.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.delivery.practices.spi.FeedbackSendState;
import de.tum.cit.aet.hephaestus.delivery.practices.spi.WorkCopyGenerations;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.workspaces.practices.spi.FeedbackDestination;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

class MonotoneCopyTest extends AbstractFeedbackDeliveryIntegrationTest {
    @Autowired
    private WorkCopyGenerations generations;

    @Test
    void neverPostsAnUnstartedCopyBelowTheRestoredFloor() {
        prepare(false);
        var marker = DeliveryKeys.workMarkerOf(
                        Objects.requireNonNull(children().getFirst().getWriteMarker()))
                .orElseThrow();
        generations.raiseFloor(
                workspace.getId(),
                developerId,
                Objects.requireNonNull(marker.lane()),
                Objects.requireNonNull(marker.gen()) + 1);

        sender.send(workspace.getId(), feedbackId);

        assertThat(provider.summaryCreates).isZero();
        assertThat(current().getState()).isEqualTo(FeedbackState.REPLACED);
        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.WITHHELD);
        assertThat(jdbc.queryForObject("""
                        SELECT stop_reason FROM agent_action
                        WHERE workspace_id = ? AND lane_key = ? AND kind = 'DELIVER_FEEDBACK'
                        """, String.class, workspace.getId(), executionLane(feedbackId)))
                .isEqualTo("SUPERSEDED");
    }

    @Test
    void showsTheOlderCopyAsReplacedWhenAnotherSendRaisesTheLaneGeneration() {
        prepare(false);
        var newer = piece(FeedbackDestination.ON_WORK, FeedbackState.READY, null);
        summary(newer, FeedbackCopyState.PLANNED);
        bind(newer, supportingResult);
        new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> sendQueue.queue(
                        store.lock(workspace.getId(), newer.getId()),
                        FeedbackSendAction.POST,
                        FeedbackSendState.PENDING));

        sender.send(workspace.getId(), feedbackId);

        assertThat(provider.summaryCreates).isZero();
        assertThat(current().getState()).isEqualTo(FeedbackState.REPLACED);
        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.WITHHELD);
        assertThat(sends.findById(newer.getId()))
                .hasValueSatisfying(send -> assertThat(send.getState()).isEqualTo(FeedbackSendState.PENDING));
    }
}
