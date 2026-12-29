package de.tum.cit.aet.hephaestus.reviews.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.AgentCapacityProperties;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunHold;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.model.FrozenRunModel;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelAdmission;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelBudgets;
import de.tum.cit.aet.hephaestus.agentruns.usage.LlmBudgetBlockReason;
import de.tum.cit.aet.hephaestus.reviews.handler.RuntimeReviewTestData;
import de.tum.cit.aet.hephaestus.reviews.review.SavedTrialInputs;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStart;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStart.SourceWait;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.contract.DataHandlingTier;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer.WaitReason;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

/** A review waits for a tool that refuses this server for now, before its claim starts or composes anything. */
class ReviewJobSourceHoldTest extends BaseUnitTest {
    private final ReviewJobRepository jobs = mock(ReviewJobRepository.class);
    private final ReviewMemberAiPolicy policy = mock(ReviewMemberAiPolicy.class);
    private final ReviewPermission permission = mock(ReviewPermission.class);
    private final ReviewJobAssignments assignments = mock(ReviewJobAssignments.class);
    private final ReviewStart starts = mock(ReviewStart.class);
    private final RunModelBudgets budgets = mock(RunModelBudgets.class);
    private final RunModelAdmission models = mock(RunModelAdmission.class);
    private final ReviewPoolAdmission pools = mock(ReviewPoolAdmission.class);
    private final AgentRuns runs = mock(AgentRuns.class);
    private final ReviewRunKind reviewRuns = mock(ReviewRunKind.class);
    private final ReviewJob job = RuntimeReviewTestData.job();
    private final AgentRunFence fence = new AgentRunFence(job.getRunId(), job.getWorkspaceId(), 2);
    private final ReviewJobClaimService claims = new ReviewJobClaimService(
            jobs,
            policy,
            permission,
            mock(ReviewMethodVerifier.class),
            assignments,
            starts,
            budgets,
            models,
            mock(ReviewJobTelemetry.class),
            pools,
            runs,
            reviewRuns);

    @BeforeEach
    void readyToStart() {
        var capacity = mock(AgentCapacityProperties.class);
        lenient().when(capacity.reviewRetries()).thenReturn(5);
        when(runs.capacity()).thenReturn(capacity);
        lenient().when(runs.requireFacts(job.run())).thenReturn(RuntimeJobTestData.facts(job, 0));
        when(jobs.lockParentForQueuedClaim(job.getRunId())).thenReturn(Optional.of(job.getReviewId()));
        when(jobs.lockQueuedByRun(fence)).thenReturn(Optional.of(job));
        when(assignments.load(job)).thenReturn(List.of(RuntimeReviewTestData.assignment(null, null)));
        var may = new ReviewPermission.May(EnumSet.allOf(DataHandlingTier.class));
        when(permission.askBeforeClaim(job.run())).thenReturn(may);
        lenient().when(permission.askHeld(job.run())).thenReturn(may);
        lenient().when(policy.route(eq(job), any())).thenReturn(Optional.of(mock(ModelRoute.class)));
        lenient().when(budgets.verdict(anyLong(), any())).thenReturn(LlmBudgetBlockReason.NONE);
        var model = mock(FrozenRunModel.class);
        lenient().when(model.json()).thenReturn(job.getConfigSnapshot());
        lenient().when(models.readmit(any(), any())).thenReturn(Optional.of(model));
        lenient().when(models.withSessionLimit(any(), anyInt())).thenReturn(job.getConfigSnapshot());
        lenient().when(pools.claim(any(), any(), any())).thenReturn(new ReviewPoolAdmission.Claim(1, 1));
        lenient().when(starts.start(job.getWorkspaceId(), job.getReviewId())).thenReturn(true);
        lenient().when(reviewRuns.composes(job)).thenReturn(true);
    }

    /** Measuring again would find no source, and composing now would withhold the feedback for good. */
    @ParameterizedTest(name = "composing: {0}")
    @ValueSource(booleans = {false, true})
    void shouldPutTheRunBackWithoutSpendingAnAttemptWhileTheToolRefusesTheWork(boolean composing) {
        if (composing) admittedByAnEarlierAttempt();
        else when(permission.askBeforeClaim(job.run())).thenReturn(new ReviewPermission.Later(WaitReason.PAUSED));
        when(starts.sourceWait(job.getWorkspaceId(), job.getInput().itemId())).thenReturn(SourceWait.REFUSED);

        assertThat(claims.claimLeased(fence)).isEmpty();

        assertThat(job.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
        verify(runs).requeue(fence, AgentRuns.Charge.FREE, Duration.ofHours(1), AgentRunHold.SOURCE);
        verify(jobs).deleteCapturedWork(job.getWorkspaceId(), job.getId());
        verify(jobs).clearStepsWithoutResult(job.getWorkspaceId(), job.getId());
        verify(starts, never()).start(anyLong(), any());
    }

    @ParameterizedTest(name = "composing: {0}")
    @ValueSource(booleans = {false, true})
    void shouldStartTheReviewWhenTheToolAcceptsTheServerAgain(boolean composing) {
        if (composing) admittedByAnEarlierAttempt();

        assertThat(claims.claimLeased(fence))
                .hasValueSatisfying(claim -> assertThat(claim.withholdOnly()).isNull());

        assertThat(job.getStatus()).isEqualTo(ReviewJobStatus.RUNNING);
    }

    @Test
    void shouldStopWaitingForTheToolAfterSevenDays() {
        job.setSubmittedAt(Instant.now().minus(Duration.ofDays(7)).minusSeconds(1));
        lenient()
                .when(starts.sourceWait(job.getWorkspaceId(), job.getInput().itemId()))
                .thenReturn(SourceWait.REFUSED);

        assertThat(claims.claimLeased(fence)).isPresent();
    }

    @Test
    void shouldWaitForThePausedToolAtAnyAgeAndWithoutSpendingAnAttempt() {
        job.setSubmittedAt(Instant.now().minus(Duration.ofDays(30)));
        when(starts.sourceWait(job.getWorkspaceId(), job.getInput().itemId())).thenReturn(SourceWait.PAUSED);

        assertThat(claims.claimLeased(fence)).isEmpty();

        assertThat(job.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
        verify(runs).requeue(fence, AgentRuns.Charge.FREE, Duration.ofHours(1), AgentRunHold.SOURCE_PAUSED);
        verify(jobs, never()).deleteCapturedWork(anyLong(), any());
        verify(jobs, never()).clearStepsWithoutResult(anyLong(), any());
        verify(starts, never()).start(anyLong(), any());
    }

    @Test
    void shouldWaitToComposeWhileTheChannelIsPaused() {
        admittedByAnEarlierAttempt();
        when(permission.askBeforeClaim(job.run())).thenReturn(new ReviewPermission.Later(WaitReason.PAUSED));
        when(assignments.caseState(job.getWorkspaceId(), job.getReviewId()))
                .thenReturn(SavedTrialInputs.State.LIVE_PAUSED);
        when(starts.sourceWait(job.getWorkspaceId(), job.getInput().itemId())).thenReturn(SourceWait.PAUSED);

        assertThat(claims.claimLeased(fence)).isEmpty();

        verify(runs).requeue(fence, AgentRuns.Charge.FREE, Duration.ofHours(1), AgentRunHold.SOURCE_PAUSED);
        verify(jobs, never()).deleteCapturedWork(anyLong(), any());
    }

    @Test
    void shouldComposeFromTheStoredResultsWhileTheToolIsPaused() {
        admittedByAnEarlierAttempt();
        when(starts.sourceWait(job.getWorkspaceId(), job.getInput().itemId())).thenReturn(SourceWait.PAUSED);

        assertThat(claims.claimLeased(fence))
                .hasValueSatisfying(claim -> assertThat(claim.withholdOnly()).isNull());
    }

    private void admittedByAnEarlierAttempt() {
        job.setAdmissionAttempt(0);
        job.setAdmissionDigest("a".repeat(64));
        ReflectionTestUtils.setField(job, "attempt", 1);
    }
}
