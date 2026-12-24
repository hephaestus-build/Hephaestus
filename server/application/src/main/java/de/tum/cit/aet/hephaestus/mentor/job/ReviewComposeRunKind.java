package de.tum.cit.aet.hephaestus.mentor.job;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunRef;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunStopReason;
import de.tum.cit.aet.hephaestus.agentruns.run.WorkspaceRunHandler;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.context.ReviewAttemptCustody;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService.AdmissionIdentity;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewRunKind;
import de.tum.cit.aet.hephaestus.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * The reaper's side of a review's composition run. It drives the review job that its review run admitted, which keeps
 * its attempt counter and retry limit across both runs (ADR 0061 § Retry). So a lost or ended composition moves the
 * job with its run: a lost lease continues on a successor with the same retry budget, a passed deadline continues on a
 * successor that spends an attempt, and a run that ends without its holder past its retries closes the review as
 * partial, because nothing confirmed each destination. Either way the attempt's
 * held inputs go, where this replica holds them.
 */
@Component
@ConditionalOnServerRole
public class ReviewComposeRunKind implements WorkspaceRunHandler {
    private final ReviewRunKind review;
    private final ReviewJobRepository jobs;
    private final ReviewAttemptCustody custody;

    ReviewComposeRunKind(ReviewRunKind review, ReviewJobRepository jobs, ReviewAttemptCustody custody) {
        this.review = review;
        this.jobs = jobs;
        this.custody = custody;
    }

    @Override
    public AgentRunKind kind() {
        return AgentRunKind.REVIEW_COMPOSE;
    }

    @Override
    public int retries() {
        return review.retries();
    }

    @Override
    public Optional<Members.Work> work(AgentRunRef run) {
        return review.work(run);
    }

    @Override
    public void lock(AgentRunRef run) {
        review.lock(run);
    }

    @Override
    public LossOutcome lost(AgentRunFence fence) {
        release(fence.runId(), fence.workspaceId(), fence.epoch());
        return review.continueExpiredComposition(fence);
    }

    @Override
    public LossOutcome overdue(AgentRunFence fence) {
        release(fence.runId(), fence.workspaceId(), fence.epoch());
        return review.continueOverdueComposition(fence);
    }

    @Override
    public void refused(AgentRunRef run, int lastEpoch, ServingAnswer.@Nullable EndReason cause) {
        release(run.id(), run.workspaceId(), lastEpoch);
        review.refused(run, lastEpoch, cause);
    }

    @Override
    public void ended(AgentRunRef run, int lastEpoch, AgentRunStopReason reason) {
        release(run.id(), run.workspaceId(), lastEpoch);
        review.ended(run, lastEpoch, reason);
    }

    private void release(UUID runId, long workspaceId, int epoch) {
        jobs.findIdByRun(runId, workspaceId)
                .ifPresent(jobId -> custody.release(
                        new AdmissionIdentity(jobId, workspaceId, ReviewRunKind.attempt(epoch), runId)));
    }
}
