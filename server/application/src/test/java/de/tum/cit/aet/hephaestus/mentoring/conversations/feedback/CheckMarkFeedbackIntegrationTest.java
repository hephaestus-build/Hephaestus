package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.mentoring.conversations.settings.MentoringSwitchFixtures;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackCheckStage;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckMarkChanged;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckMarkKind;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewSettingsFixtures;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckMarkService;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class CheckMarkFeedbackIntegrationTest extends AbstractFeedbackIntegrationTest {
    @Autowired
    FeedbackMarkListener feedbackMarks;

    @Autowired
    CheckMarkService marks;

    @Autowired
    FeedbackGate gate;

    @Test
    void shouldWithholdUnsentFeedbackOnAnIncorrectMark() {
        var parent = piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.READY, null);
        var check = check();
        bind(parent, check);
        marks.create(workspace.getId(), check.getId(), CheckMarkKind.INCORRECT, developerId, "Incorrect finding");
        var row = feedback.findById(parent.getId()).orElseThrow();
        assertThat(row.getState()).isEqualTo(FeedbackState.WITHHELD);
        assertThat(row.getStopReason()).isEqualTo(FeedbackStopReason.CHECK_MARKED_INCORRECT);
    }

    @Test
    void shouldKeepUnknownVisibilityWhenTheBasisIsMarkedIncorrect() {
        var parent = piece(FeedbackDestination.ON_WORK, FeedbackState.UNCONFIRMED, null);
        var check = check();
        bind(parent, check);
        var copy = summary(parent, FeedbackCopyState.WRITE_STARTED);
        marks.create(workspace.getId(), check.getId(), CheckMarkKind.INCORRECT, developerId, "Incorrect finding");
        assertThat(feedback.findById(parent.getId()).orElseThrow().getState()).isEqualTo(FeedbackState.UNCONFIRMED);
        assertThat(copies.findById(copy.getId()).orElseThrow().getState()).isEqualTo(FeedbackCopyState.WRITE_STARTED);
        assertThat(sends.findById(parent.getId())).isEmpty();
    }

    @Test
    void shouldKeepAcceptedMarksOutOfDeliveryMutation() {
        var parent = piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.READY, null);
        var check = check();
        bind(parent, check);
        feedbackMarks.marked(new CheckMarkChanged(
                UUID.randomUUID(), workspace.getId(), check.getId(), CheckMarkKind.ACCEPTED, false, AT));
        assertThat(feedback.findById(parent.getId()).orElseThrow().getState()).isEqualTo(FeedbackState.READY);
    }

    @Test
    void shouldKeepFeedbackReadyWhenAnAcceptedMarkIsRemoved() {
        var parent = piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.READY, null);
        var check = negativeCheck();
        bind(parent, check);
        var mark = marks.create(
                workspace.getId(), check.getId(), CheckMarkKind.ACCEPTED, developerId, "This tradeoff is accepted");
        assertThat(feedback.findById(parent.getId()).orElseThrow().getState()).isEqualTo(FeedbackState.READY);
        marks.remove(workspace.getId(), check.getId(), mark.getId(), developerId, "Reconsider the tradeoff");
        assertThat(feedback.findById(parent.getId()).orElseThrow().getState()).isEqualTo(FeedbackState.READY);
    }

    @Test
    void shouldKeepFeedbackHiddenWhileItsModeIsOffAfterTheMarkIsRemoved() {
        // The gate asks for the mode of the practice only in a workspace that reviews whose sending was not paused
        // since the review.
        jdbc.update("UPDATE workspace SET practices_enabled=true WHERE id=?", workspace.getId());
        ReviewSettingsFixtures.row(PostgreSQLTestContainer.ownerJdbc(), workspace.getId());
        MentoringSwitchFixtures.sharedTimesOff(workspace.getId(), 4);
        jdbc.update("UPDATE review SET rollout_revision=4 WHERE workspace_id=? AND id=?", workspace.getId(), reviewId);
        var parent = piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.READY, null);
        var check = negativeCheck();
        bind(parent, check);
        var mark = marks.create(
                workspace.getId(), check.getId(), CheckMarkKind.INCORRECT, developerId, "The basis is incorrect");
        jdbc.update(
                "UPDATE practice SET feedback_mode='OFF' WHERE workspace_id=? AND id=?",
                workspace.getId(),
                check.getPracticeId());
        marks.remove(workspace.getId(), check.getId(), mark.getId(), developerId, "The basis is verified");
        // Ready feedback is checked each time that the page is read, so turning the practice on again shows it.
        var restored = feedback.findById(parent.getId()).orElseThrow();
        assertThat(restored.getState()).isEqualTo(FeedbackState.READY);
        assertThat(OrganizationJobs.workspace(workspace.getId())
                        .call(() -> gate.evaluate(restored, FeedbackCheckStage.EGRESS))
                        .reason())
                .isEqualTo(FeedbackStopReason.FEEDBACK_OFF);
    }
}
