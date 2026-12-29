package de.tum.cit.aet.hephaestus.reviews.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRun;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunHold;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.model.FrozenRunModelCheck;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxKind;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxes;
import de.tum.cit.aet.hephaestus.reviews.spi.AfterReview;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class ReviewFeedbackHandoffTest extends BaseUnitTest {
    private final ReviewJobAssignments assignments = mock(ReviewJobAssignments.class);
    private final AfterReview feedback = mock(AfterReview.class);
    private final ReviewRunKind runs = mock(ReviewRunKind.class);
    private final AgentSandboxes owner = mock(AgentSandboxes.class);
    private final ReviewMemberAiPolicy memberAi = mock(ReviewMemberAiPolicy.class);
    private final FrozenRunModelCheck models = mock(FrozenRunModelCheck.class);
    private final ReviewEnd end = mock(ReviewEnd.class);
    private final ReviewSavedObservations observations = mock(ReviewSavedObservations.class);
    private final ReviewFeedbackHandoff handoff = new ReviewFeedbackHandoff(
            assignments, feedback, runs, owner, mock(ReviewSandboxBinding.class), memberAi, models, end, observations);
    private final AgentRunFence fence = new AgentRunFence(UUID.randomUUID(), 1, 1);
    private final AgentSandboxes.LiveSandbox sandbox = new AgentSandboxes.LiveSandbox(
            UUID.randomUUID(), 1, "review:" + UUID.randomUUID(), AgentSandboxKind.REVIEW);
    private final SandboxRun request = new SandboxRun(sandbox, fence, AgentRunKind.REVIEW, 0);
    private final ReviewJob job = new ReviewJob();

    private AfterReview.Attempt attempt() {
        return new AfterReview.Attempt(job.getId(), job.getWorkspaceId(), job.getAttempt(), fence.runId());
    }

    @BeforeEach
    void startMeasuring() {
        job.setId(UUID.randomUUID());
        job.setReviewId(UUID.randomUUID());
        var config = new JsonMapper().createObjectNode().put(ReviewSandboxBinding.FEEDBACK, false);
        config.putObject("model");
        job.setConfigSnapshot(config);
    }

    @Test
    void shouldLeaveAnUnfinishedMeasurementInItsClaim() {
        assertThat(handoff.handOn(request, job)).isFalse();
        verifyNoInteractions(feedback, runs, owner);
    }

    @Test
    void shouldUseTheSameClaimToSealWhenThereIsNoReader() {
        when(assignments.readyToSeal(job, List.of())).thenReturn(true);
        assertThat(handoff.handOn(request, job)).isFalse();
        verify(feedback).wantsHandoff(attempt());
        verifyNoInteractions(runs, owner);
    }

    @Test
    void shouldRecordWhenTheProgramHasNoFeedbackModel() {
        job.setConfigSnapshot(ReviewJob.programConfig());
        when(assignments.readyToSeal(job, List.of())).thenReturn(true);
        when(feedback.wantsHandoff(attempt())).thenReturn(true);

        assertThat(handoff.handOn(request, job)).isFalse();

        verify(feedback).modelUnavailable(job.getWorkspaceId(), job.getReviewId());
        verifyNoInteractions(runs, owner);
    }

    @Test
    void shouldKeepTheObservationsWhenThePinnedModelIsNoLongerAvailable() {
        when(assignments.readyToSeal(job, List.of())).thenReturn(true);
        when(feedback.wantsHandoff(attempt())).thenReturn(true);
        var route = mock(ModelRoute.class);
        when(memberAi.route(job, List.of())).thenReturn(Optional.of(route));

        assertThat(handoff.handOn(request, job)).isFalse();

        verify(models).stillResolvesTo(route, job.getConfigSnapshot());
        verify(feedback).modelUnavailable(job.getWorkspaceId(), job.getReviewId());
        verifyNoInteractions(runs, owner);
    }

    @Test
    void shouldKeepTheObservationsWhenAWriterNoLongerAllowsFeedback() {
        when(assignments.readyToSeal(job, List.of())).thenReturn(true);
        when(feedback.wantsHandoff(attempt())).thenReturn(true);
        when(observations.writerRefusesAi(job)).thenReturn(true);

        assertThat(handoff.handOn(request, job)).isFalse();

        verify(feedback).modelUnavailable(job.getWorkspaceId(), job.getReviewId());
        verifyNoInteractions(memberAi, runs, owner);
    }

    @Test
    void shouldRequeueOnlyOnceAndTakeBackTheMeasuringSandbox() {
        when(assignments.readyToSeal(job, List.of())).thenReturn(true);
        when(feedback.wantsHandoff(attempt())).thenReturn(true);
        var route = mock(ModelRoute.class);
        when(memberAi.route(job, List.of())).thenReturn(Optional.of(route));
        when(models.stillResolvesTo(route, job.getConfigSnapshot())).thenReturn(true);
        when(runs.requeue(job.getId(), fence, AgentRuns.Charge.FREE, Duration.ZERO, AgentRunHold.SANDBOX_ROOM))
                .thenReturn(true);

        assertThat(handoff.handOn(request, job)).isTrue();
        assertThat(handoff.handOn(request, job)).isFalse();

        verify(runs).requeue(job.getId(), fence, AgentRuns.Charge.FREE, Duration.ZERO, AgentRunHold.SANDBOX_ROOM);
        verify(end).recordExecution(job);
        verify(owner).revoke(sandbox, AgentSandboxes.Revocation.CARRIES_SOURCE);
        assertThat(ReviewSandboxBinding.feedback(job.getConfigSnapshot())).isTrue();
    }
}
