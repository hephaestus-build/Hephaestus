package de.tum.cit.aet.hephaestus.reviews.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunHold;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunRef;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelAdmission;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelPools;
import de.tum.cit.aet.hephaestus.reviews.handler.RuntimeReviewTestData;
import de.tum.cit.aet.hephaestus.reviews.review.SavedTrialInputs;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentProgress;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStart;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStart.SourceWait;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.ActiveWorkspaceIds;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

/** The dispatch asks the source of a due review before it starts a sandbox for it. */
class ReviewPoolAdmissionSourceTest extends BaseUnitTest {
    private static final long POOL = 7;

    private final ReviewJobRepository jobs = mock(ReviewJobRepository.class);
    private final RunModelPools pools = mock(RunModelPools.class);
    private final RunModelAdmission models = mock(RunModelAdmission.class);
    private final ReviewAssignmentProgress progress = mock(ReviewAssignmentProgress.class);
    private final AgentRuns runs = mock(AgentRuns.class);
    private final ReviewStart starts = mock(ReviewStart.class);
    private final ReviewJobAssignments assignments = mock(ReviewJobAssignments.class);
    private final ReviewSourceHold sourceHold = new ReviewSourceHold(jobs, starts, runs, assignments);
    private final ReviewPoolAdmission admission = new ReviewPoolAdmission(
            jobs,
            pools,
            models,
            progress,
            assignments,
            runs,
            mock(ActiveWorkspaceIds.class),
            sourceHold,
            new SimpleMeterRegistry());

    private final ReviewJob refused = RuntimeReviewTestData.job();
    private final AgentRunRef run = new AgentRunRef(refused.getRunId(), refused.getWorkspaceId());

    @BeforeEach
    void idlePool() {
        lenient().when(jobs.findStartingModels()).thenReturn(List.of());
        lenient().when(jobs.poolLoad(POOL)).thenReturn(List.of());
        lenient().when(models.schemaVersion()).thenReturn(1);
        lenient().when(pools.poolFor(any())).thenReturn(POOL);
        lenient().when(pools.poolLabel(anyLong())).thenReturn("shared");
        lenient().when(progress.endedPracticeCounts(any())).thenReturn(Map.of());
        when(jobs.findByRunIdAndWorkspaceId(run.id(), run.workspaceId())).thenReturn(Optional.of(refused));
        lenient()
                .when(starts.sourceWait(
                        refused.getWorkspaceId(), refused.getInput().itemId()))
                .thenReturn(SourceWait.REFUSED);
    }

    @ParameterizedTest
    @EnumSource(
            value = AgentRunKind.class,
            names = {"REVIEW", "REVIEW_COMPOSE"})
    void shouldHoldTheRunForItsSourceAndStartNoSandbox(AgentRunKind kind) {
        when(assignments.caseState(refused.getWorkspaceId(), refused.getReviewId()))
                .thenReturn(SavedTrialInputs.State.REFUSED);
        when(runs.hold(run, AgentRunHold.SOURCE, Duration.ofHours(1))).thenReturn(true);
        var pass = admission.pass(EnumSet.of(kind));

        assertThat(pass.admits(new AgentRuns.DueRun(run, kind, "review"))).isFalse();

        verify(runs).hold(run, AgentRunHold.SOURCE, Duration.ofHours(1));
        verify(jobs).deleteCapturedWork(refused.getWorkspaceId(), refused.getId());
        verify(jobs).clearStepsWithoutResult(refused.getWorkspaceId(), refused.getId());
    }

    @Test
    void shouldDispatchANewCompositionWhileTheProviderIsSuspended() {
        refused.setAdmissionAttempt(refused.getAttempt());
        refused.setAdmissionDigest("a".repeat(64));
        when(starts.sourceWait(refused.getWorkspaceId(), refused.getInput().itemId()))
                .thenReturn(SourceWait.PAUSED);

        assertThat(sourceHold.hold(run)).isFalse();

        verify(runs, never()).hold(any(), any(), any());
    }

    @Test
    void shouldWaitToComposeWhileTheChannelIsPaused() {
        refused.setAdmissionAttempt(0);
        refused.setAdmissionDigest("a".repeat(64));
        ReflectionTestUtils.setField(refused, "attempt", 1);
        when(assignments.caseState(refused.getWorkspaceId(), refused.getReviewId()))
                .thenReturn(SavedTrialInputs.State.LIVE_PAUSED);
        when(starts.sourceWait(refused.getWorkspaceId(), refused.getInput().itemId()))
                .thenReturn(SourceWait.PAUSED);

        assertThat(sourceHold.hold(run)).isTrue();

        verify(runs).hold(run, AgentRunHold.SOURCE_PAUSED, Duration.ofHours(1));
        verify(jobs, never()).deleteCapturedWork(anyLong(), any());
    }

    @Test
    void shouldLeaveASavedTrialToItsOwnAccessCheck() {
        when(assignments.savedTrial(refused)).thenReturn(true);
        assertThat(sourceHold.hold(run)).isFalse();
        verify(runs, never()).hold(any(), any(), any());
    }

    /** A hold would keep it back for an hour after the other trial ends. */
    @Test
    void shouldKeepATrialDueWhileTheWorkspaceRunsAsManyAsItMay() {
        when(assignments.trialWaits(refused)).thenReturn(true);

        assertThat(sourceHold.hold(run)).isTrue();

        verify(runs, never()).hold(any(), any(), any());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldGiveThePlaceInThePoolToTheNextReview(boolean pausedTrial) {
        if (pausedTrial)
            when(assignments.caseState(refused.getWorkspaceId(), refused.getReviewId()))
                    .thenReturn(SavedTrialInputs.State.PAUSED);
        var next = new AgentRunRef(UUID.randomUUID(), refused.getWorkspaceId());
        when(jobs.findByRunIdAndWorkspaceId(next.id(), next.workspaceId())).thenReturn(Optional.empty());
        var queued = List.of(queued(run), queued(next));
        when(jobs.findQueuedModels(any())).thenReturn(queued);
        var pass = admission.pass(EnumSet.of(AgentRunKind.REVIEW));
        var due = List.of(
                new AgentRuns.DueRun(run, AgentRunKind.REVIEW, "first"),
                new AgentRuns.DueRun(next, AgentRunKind.REVIEW, "second"));
        pass.read(due);

        assertThat(due.stream().map(pass::admits)).containsExactly(false, true);
        if (pausedTrial) verify(runs).hold(run, AgentRunHold.SOURCE_PAUSED, Duration.ofSeconds(30));
        else verify(runs).hold(run, AgentRunHold.SOURCE, Duration.ofHours(1));
    }

    @Test
    void shouldAdmitAReviewWithoutOpenPracticesToAFullPoolUnlessItsSourceHoldsIt() {
        var next = new AgentRunRef(UUID.randomUUID(), refused.getWorkspaceId());
        var sealing = new AgentRunRef(UUID.randomUUID(), refused.getWorkspaceId());
        when(jobs.findByRunIdAndWorkspaceId(sealing.id(), sealing.workspaceId()))
                .thenReturn(Optional.empty());
        var measured = queued(run);
        UUID measuredJob = measured.getJobId();
        var staged = queued(sealing);
        UUID stagedJob = staged.getJobId();
        var open = queued(next);
        when(jobs.findQueuedModels(any())).thenReturn(List.of(measured, staged, open));
        var running = mock(ReviewJobRepository.PoolLoad.class);
        when(running.getJobId()).thenReturn(UUID.randomUUID());
        when(running.getPractices()).thenReturn(1);
        when(running.getSessionLimit()).thenReturn(null);
        when(jobs.poolLoad(POOL)).thenReturn(List.of(running));
        when(pools.measurementRoom(anyInt(), anyInt())).thenReturn(1);
        when(progress.endedPracticeCounts(any())).thenReturn(Map.of(measuredJob, 1, stagedJob, 1));
        var pass = admission.pass(EnumSet.of(AgentRunKind.REVIEW));
        var due = List.of(
                new AgentRuns.DueRun(run, AgentRunKind.REVIEW, "first"),
                new AgentRuns.DueRun(sealing, AgentRunKind.REVIEW, "second"),
                new AgentRuns.DueRun(next, AgentRunKind.REVIEW, "third"));
        pass.read(due);

        assertThat(due.stream().map(pass::admits)).containsExactly(false, true, false);
        verify(runs).hold(run, AgentRunHold.SOURCE, Duration.ofHours(1));
    }

    @Test
    void shouldStartTheSandboxOnceTheReviewIsOlderThanSevenDays() {
        when(assignments.caseState(refused.getWorkspaceId(), refused.getReviewId()))
                .thenReturn(SavedTrialInputs.State.REFUSED);
        refused.setSubmittedAt(Instant.now().minus(Duration.ofDays(7)).minusSeconds(1));

        assertThat(admission
                        .pass(EnumSet.of(AgentRunKind.REVIEW))
                        .admits(new AgentRuns.DueRun(run, AgentRunKind.REVIEW, "review")))
                .isTrue();
        verify(runs, never()).hold(any(), any(), any());
    }

    /** The claim decides with its own reason, and the runs behind it still get their sandboxes. */
    @Test
    void shouldStartTheSandboxWhenTheSourceCannotBeAsked() {
        when(starts.sourceWait(refused.getWorkspaceId(), refused.getInput().itemId()))
                .thenThrow(new IllegalStateException("fixture"));

        assertThat(admission
                        .pass(EnumSet.of(AgentRunKind.REVIEW))
                        .admits(new AgentRuns.DueRun(run, AgentRunKind.REVIEW, "review")))
                .isTrue();
    }

    private static ReviewJobRepository.QueuedModel queued(AgentRunRef run) {
        var model = mock(ReviewJobRepository.QueuedModel.class);
        when(model.getRunId()).thenReturn(run.id());
        when(model.getJobId()).thenReturn(UUID.randomUUID());
        lenient().when(model.getSchemaVersion()).thenReturn(1);
        lenient().when(model.getConnectionId()).thenReturn(1L);
        lenient().when(model.getModelId()).thenReturn(1L);
        when(model.getPractices()).thenReturn(1);
        return model;
    }
}
