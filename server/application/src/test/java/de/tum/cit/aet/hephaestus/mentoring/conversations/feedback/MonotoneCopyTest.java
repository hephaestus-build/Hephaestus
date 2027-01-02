package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.commands.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackSendState;
import de.tum.cit.aet.hephaestus.context.commands.spi.WorkCopyGenerations;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackState;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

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

        sender.run(feedbackId);

        assertThat(provider.summaryCreates).isZero();
        assertThat(current().getState()).isEqualTo(FeedbackState.REPLACED);
        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.WITHHELD);
        assertThat(jdbc.queryForObject("""
                        SELECT stop_reason FROM agent_action
                        WHERE workspace_id = ? AND lane_key = ? AND operation = 'POST'
                        """, String.class, workspace.getId(), executionLane(feedbackId)))
                .isEqualTo("SUPERSEDED");
    }

    @Test
    void showsTheOlderCopyAsReplacedWhenAnotherSendRaisesTheLaneGeneration() {
        prepare(false);
        var newer = piece(FeedbackDestination.ON_WORK, FeedbackState.READY, null);
        summary(newer, FeedbackCopyState.PLANNED);
        bind(newer, supportingCheck);
        EarlierFeedback.queuePost(context, newer, null);

        sender.run(feedbackId);

        assertThat(provider.summaryCreates).isZero();
        assertThat(current().getState()).isEqualTo(FeedbackState.REPLACED);
        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.WITHHELD);
        assertThat(sends.findById(newer.getId()))
                .hasValueSatisfying(send -> assertThat(send.getState()).isEqualTo(FeedbackSendState.PENDING));
    }
}
