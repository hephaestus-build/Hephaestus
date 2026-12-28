package de.tum.cit.aet.hephaestus.reviews.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.AgentCapacityProperties;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunRef;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunStopReason;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUsage;
import de.tum.cit.aet.hephaestus.agentruns.usage.ModelCallFailure;
import de.tum.cit.aet.hephaestus.mentor.job.CompositionInputsRelease;
import de.tum.cit.aet.hephaestus.mentor.job.ReviewCompositionContinuation;
import de.tum.cit.aet.hephaestus.mentor.job.ReviewCompositionResume;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackRepair;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.context.JobEvidenceFiles;
import de.tum.cit.aet.hephaestus.reviews.review.PracticeReviewProperties;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewEngines;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentStore;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewFeedbackRepairs;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewProducerPin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStart;
import de.tum.cit.aet.hephaestus.testconfig.ReviewJobFixtures;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;

/** Runs terminal writes, requeues and post-commit input release against a test job. */
public final class CompositionEndFixture {
    private final ReviewJob job;
    private final AgentRunFence fence;
    private final ReviewCompositionBasisRepository bases = mock(ReviewCompositionBasisRepository.class);
    private final ReviewJobRepository jobs = mock(ReviewJobRepository.class);
    private final AgentRuns runs = mock(AgentRuns.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final ReviewStart reviewStart = mock(ReviewStart.class);
    private final AgentRunRef successor;
    private final RunModelUsage usage = mock(RunModelUsage.class, CALLS_REAL_METHODS);
    public final ReviewJobTerminal terminal;
    public final ProviderOutages outages;

    public CompositionEndFixture(
            ReviewJob job,
            AgentCapacityProperties capacity,
            PracticeReviewProperties properties,
            FeedbackRepair repairs) {
        this.job = job;
        this.fence = new AgentRunFence(job.getRunId(), job.getWorkspaceId(), ReviewRunKind.epoch(job.getAttempt()));
        successor = new AgentRunRef(UUID.randomUUID(), fence.workspaceId());
        var mapper = new JsonMapper();
        var receipts = mock(AttemptCopyReceipts.class);
        var meters = new SimpleMeterRegistry();
        lenient().when(runs.capacity()).thenReturn(capacity);
        var reviewRuns = new ReviewRunKind(
                jobs,
                runs,
                properties,
                mock(ReviewJobAssignments.class),
                receipts,
                reviewStart,
                mock(ReviewEngines.class),
                forReviews(repairs),
                meters,
                events,
                mock(ReviewJobLifecycleService.class),
                mock(ReviewPermission.class));
        var continuation = new ReviewCompositionContinuation(
                bases,
                mock(JobEvidenceFiles.class),
                receipts,
                mapper,
                mock(ReviewAssignmentStore.class),
                repairs,
                capacity,
                runs,
                new ReviewCompositionResume(
                        receipts, jobs, mock(ReviewProducerPin.class), capacity, runs, reviewStart));
        var release = new CompositionInputsRelease(jobs, continuation);
        doAnswer(call -> {
                    release.ended(call.getArgument(0));
                    return null;
                })
                .when(events)
                .publishEvent(any(CompositionAttemptEnded.class));
        terminal = new ReviewJobTerminal(jobs, runs, continuation, events);
        outages = new ProviderOutages(reviewRuns, usage, capacity, meters);

        when(runs.requireFacts(fence.run())).thenReturn(RuntimeJobTestData.facts(job, 0));
        when(jobs.findById(job.getId())).thenReturn(Optional.of(job));
        when(jobs.lockById(job.getId())).thenReturn(Optional.of(job));
        when(runs.end(eq(fence), any())).thenReturn(AgentRuns.EndOutcome.ENDED);
        when(jobs.transitionStatusOwnedBy(
                        eq(job.getId()), any(), any(), isNull(), eq(fence.runId()), eq(job.getAttempt())))
                .thenAnswer(call -> {
                    ReviewJobFixtures.withStatus(job, call.getArgument(1));
                    return 1;
                });
        when(jobs.failCompositionUnconfirmed(
                        eq(job.getId()), eq(fence.runId()), eq(job.getAttempt()), any(), any(), any()))
                .thenAnswer(call -> {
                    ReviewJobFixtures.withStatus(job, ReviewJobStatus.FAILED);
                    job.dropReport(call.getArgument(5, RefusalOutcome.class));
                    return 1;
                });
        when(runs.continueAfter(eq(fence.run()), eq(fence.epoch()), eq(AgentRuns.Charge.SPEND), any(), any(), any()))
                .thenReturn(successor);
        when(jobs.queueOnNextRun(job.getId(), fence.runId(), job.getAttempt(), successor.id()))
                .thenAnswer(call -> {
                    job.setRunId(successor.id());
                    ReviewJobFixtures.withStatus(job, ReviewJobStatus.QUEUED);
                    return 1;
                });
    }

    public AgentRunFence fence() {
        return fence;
    }

    public void retainTrace() {
        when(bases.findTrace(job.getWorkspaceId(), job.getId())).thenReturn(Optional.of("[{}]"));
    }

    public void expireProviderWindow() {
        ReflectionTestUtils.setField(job, "admittedAt", Instant.EPOCH);
        when(usage.latestFailure(fence.workspaceId(), fence.runId(), fence.epoch()))
                .thenReturn(new ModelCallFailure("upstream_stalled", null));
    }

    public void assertReleased(ReviewJobStatus status) {
        assertThat(job.getStatus()).isEqualTo(status);
        verify(runs).end(fence, ReviewJobTerminal.endReason(status));
        verify(bases).deleteForJob(job.getWorkspaceId(), job.getId());
        verify(jobs, never()).queueOnNextRun(any(), any(), anyInt(), any());
    }

    public void assertRequeued() {
        assertThat(job.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
        assertThat(job.getRunId()).isEqualTo(successor.id());
        verify(runs).end(fence, AgentRunStopReason.FAILED);
        verify(reviewStart).requeue(job.getWorkspaceId(), job.getReviewId());
        verify(events, never()).publishEvent(any(CompositionAttemptEnded.class));
        verify(bases, never()).deleteForJob(anyLong(), any());
    }

    /** The review run's view of the repair that the composer uses: production serves both from one service. */
    static ReviewFeedbackRepairs forReviews(FeedbackRepair repairs) {
        return new ReviewFeedbackRepairs() {
            @Override
            public boolean pending(long workspaceId, UUID reviewId) {
                return repairs.pending(workspaceId, reviewId);
            }

            @Override
            public void stop(long workspaceId, UUID reviewId, String reason) {
                repairs.stop(workspaceId, reviewId, reason);
            }
        };
    }
}
