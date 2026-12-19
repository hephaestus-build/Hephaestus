package de.tum.cit.aet.hephaestus.reviews.agent.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.AgentCapacityProperties;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunStopReason;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.mentor.agent.job.CompositionInputsRelease;
import de.tum.cit.aet.hephaestus.mentor.agent.job.ReviewCompositionContinuation;
import de.tum.cit.aet.hephaestus.mentor.agent.job.ReviewCompositionResume;
import de.tum.cit.aet.hephaestus.mentor.practices.spi.FeedbackRepair;
import de.tum.cit.aet.hephaestus.reviews.agent.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.agent.context.JobEvidenceFiles;
import de.tum.cit.aet.hephaestus.reviews.agent.handler.RuntimeReviewTestData;
import de.tum.cit.aet.hephaestus.reviews.practices.review.PracticeReviewProperties;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewAssignmentStore;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewProducerPin;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewStart;
import de.tum.cit.aet.hephaestus.testconfig.ReviewJobFixtures;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class ReviewProviderCloseTest {

    @Test
    void shouldStopRepairsAndReleaseTheBasisWhenTheProviderWindowEnds() {
        var job = RuntimeReviewTestData.job();
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.RUNNING);
        job.setAdmissionAttempt(job.getAttempt());
        job.setAdmissionDigest("a".repeat(64));
        long workspaceId = job.getWorkspaceId();
        var jobId = job.getId();
        var fence = new AgentRunFence(job.getRunId(), workspaceId, ReviewRunKind.epoch(job.getAttempt()));
        var jobs = mock(ReviewJobRepository.class);
        when(jobs.lockById(jobId)).thenReturn(Optional.of(job));
        when(jobs.findById(jobId)).thenReturn(Optional.of(job));
        when(jobs.failCompositionUnconfirmed(eq(jobId), eq(fence.runId()), eq(job.getAttempt()), any(), any()))
                .thenAnswer(call -> {
                    ReviewJobFixtures.withStatus(job, ReviewJobStatus.FAILED);
                    job.setOutput(call.getArgument(4, JsonNode.class));
                    return 1;
                });
        var runs = mock(AgentRuns.class);
        when(runs.end(fence, AgentRunStopReason.FAILED)).thenReturn(AgentRuns.EndOutcome.ENDED);
        var bases = mock(ReviewCompositionBasisRepository.class);
        when(bases.findTrace(workspaceId, jobId)).thenReturn(Optional.of("[{}]"));
        var repairs = mock(FeedbackRepair.class);
        var events = mock(ApplicationEventPublisher.class);
        var receipts = mock(AttemptCopyReceipts.class);
        var capacity = mock(AgentCapacityProperties.class);
        var mapper = new JsonMapper();
        var reviewRuns = new ReviewRunKind(
                jobs,
                runs,
                capacity,
                mock(PracticeReviewProperties.class),
                mock(ReviewJobAssignments.class),
                receipts,
                mapper,
                mock(ReviewStart.class),
                CompositionEndFixture.forReviews(repairs),
                new SimpleMeterRegistry(),
                events,
                mock(ReviewJobLifecycleService.class));
        var continuation = new ReviewCompositionContinuation(
                bases,
                mock(JobEvidenceFiles.class),
                receipts,
                mapper,
                mock(ReviewAssignmentStore.class),
                repairs,
                capacity,
                new ReviewCompositionResume(
                        receipts, jobs, mock(ReviewProducerPin.class), capacity, runs, mock(ReviewStart.class)));
        var release = new CompositionInputsRelease(jobs, continuation);
        doAnswer(call -> {
                    release.ended(call.getArgument(0));
                    return null;
                })
                .when(events)
                .publishEvent(any(CompositionAttemptEnded.class));

        assertThat(reviewRuns.endProviderUnavailable(jobId, fence)).isTrue();

        assertThat(job.getStatus()).isEqualTo(ReviewJobStatus.FAILED);
        verify(repairs).stop(workspaceId, job.getReviewId(), "PROVIDER");
        verify(bases).deleteForJob(workspaceId, jobId);
    }
}
