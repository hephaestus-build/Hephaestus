package de.tum.cit.aet.hephaestus.mentor.feedback;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.mentor.settings.FeedbackSettingsFixtures;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheckStage;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.result.ResultMarkService;
import de.tum.cit.aet.hephaestus.reviews.result.ThreadEvidence;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewSettingsFixtures;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultMarkChanged;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultMarkKind;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class ResultMarkFeedbackIntegrationTest extends AbstractFeedbackIntegrationTest {
    @Autowired
    FeedbackMarkListener feedbackMarks;

    @Autowired
    FeedbackStoreService store;

    @Autowired
    ResultMarkService marks;

    @Autowired
    ThreadEvidence threads;

    @Autowired
    FeedbackGate gate;

    @Test
    void shouldWithholdUnsentFeedbackWithoutEndingItsResultOnAnIncorrectMark() {
        var parent = piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.READY, null);
        var result = result();
        bind(parent, result);
        marks.create(workspace.getId(), result.getId(), ResultMarkKind.INCORRECT, developerId, "Incorrect finding");
        var row = feedback.findById(parent.getId()).orElseThrow();
        assertThat(row.getState()).isEqualTo(FeedbackState.WITHHELD);
        assertThat(row.getStopReason()).isEqualTo(FeedbackStopReason.RESULT_MARKED_INCORRECT);
        assertThat(results.findById(result.getId()).orElseThrow().getEndedAt()).isNull();
    }

    @Test
    void shouldKeepUnknownVisibilityWhenTheBasisIsMarkedIncorrect() {
        var parent = piece(FeedbackDestination.ON_WORK, FeedbackState.UNCONFIRMED, null);
        var result = result();
        bind(parent, result);
        var copy = summary(parent, FeedbackCopyState.WRITE_STARTED);
        marks.create(workspace.getId(), result.getId(), ResultMarkKind.INCORRECT, developerId, "Incorrect finding");
        assertThat(feedback.findById(parent.getId()).orElseThrow().getState()).isEqualTo(FeedbackState.UNCONFIRMED);
        assertThat(copies.findById(copy.getId()).orElseThrow().getState()).isEqualTo(FeedbackCopyState.WRITE_STARTED);
        assertThat(sends.findById(parent.getId())).isEmpty();
    }

    @Test
    void shouldKeepAcceptedMarksOutOfDeliveryMutation() {
        var parent = piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.READY, null);
        var result = result();
        bind(parent, result);
        feedbackMarks.marked(new ResultMarkChanged(
                UUID.randomUUID(), workspace.getId(), result.getId(), ResultMarkKind.ACCEPTED, false, AT));
        assertThat(feedback.findById(parent.getId()).orElseThrow().getState()).isEqualTo(FeedbackState.READY);
    }

    @Test
    void shouldKeepFeedbackReadyWhenAnAcceptedMarkIsRemoved() {
        var parent = piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.READY, null);
        var result = negativeResult();
        bind(parent, result);
        var mark = marks.create(
                workspace.getId(), result.getId(), ResultMarkKind.ACCEPTED, developerId, "This tradeoff is accepted");
        assertThat(feedback.findById(parent.getId()).orElseThrow().getState()).isEqualTo(FeedbackState.READY);
        marks.remove(workspace.getId(), result.getId(), mark.getId(), developerId, "Reconsider the tradeoff");
        assertThat(feedback.findById(parent.getId()).orElseThrow().getState()).isEqualTo(FeedbackState.READY);
        assertThat(results.findById(result.getId()).orElseThrow().getEndedAt()).isNull();
    }

    @Test
    void shouldKeepFeedbackHiddenWhileItsModeIsOffAfterTheMarkIsRemoved() {
        // The gate asks for the mode of the practice only in a workspace that reviews whose sending was not paused
        // since the review.
        jdbc.update("UPDATE workspace SET practices_enabled=true WHERE id=?", workspace.getId());
        ReviewSettingsFixtures.row(PostgreSQLTestContainer.ownerJdbc(), workspace.getId());
        FeedbackSettingsFixtures.pauses(workspace.getId(), 4);
        jdbc.update("UPDATE review SET rollout_revision=4 WHERE workspace_id=? AND id=?", workspace.getId(), reviewId);
        var parent = piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.READY, null);
        var result = negativeResult();
        bind(parent, result);
        var mark = marks.create(
                workspace.getId(), result.getId(), ResultMarkKind.INCORRECT, developerId, "The basis is incorrect");
        jdbc.update(
                "UPDATE practice SET feedback_mode='OFF' WHERE workspace_id=? AND id=?",
                workspace.getId(),
                result.getPracticeId());
        marks.remove(workspace.getId(), result.getId(), mark.getId(), developerId, "The basis is verified");
        // Ready feedback is checked each time that the page is read, so turning the practice on again shows it.
        var restored = feedback.findById(parent.getId()).orElseThrow();
        assertThat(restored.getState()).isEqualTo(FeedbackState.READY);
        assertThat(gate.evaluate(restored, FeedbackCheckStage.EGRESS).reason())
                .isEqualTo(FeedbackStopReason.FEEDBACK_OFF);
    }

    @Test
    void shouldFindTheWorkOfAMarkedResultOnlyInTheWorkspaceOfTheMark() {
        var parent = piece(FeedbackDestination.ON_WORK, FeedbackState.DELIVERED, AT);
        var result = negativeResult();
        bind(parent, result);
        var other = createWorkspace(
                "feedback-other",
                "Feedback other",
                "feedback-other-org",
                AccountType.ORG,
                persistUser("feedback-other-owner"));

        // A mark names its result by id. The thread decision reads whose work the result judged, and what the marked
        // feedback rests on, only in the workspace of the mark.
        assertThat(threads.owner(workspace.getId(), result.getId()))
                .contains(new ThreadEvidence.Owner(result.getDeveloperId(), result.getItemId()));
        assertThat(threads.basis(workspace.getId(), parent.getId()))
                .extracting(ResultFacts::id)
                .containsExactly(result.getId());
        assertThat(threads.owner(other.getId(), result.getId())).isEmpty();
        assertThat(threads.basis(other.getId(), parent.getId())).isEmpty();
    }
}
