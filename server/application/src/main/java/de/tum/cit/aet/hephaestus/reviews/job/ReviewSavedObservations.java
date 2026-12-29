package de.tum.cit.aet.hephaestus.reviews.job;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.handler.AdmissionConflictException;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService.AdmissionIdentity;
import de.tum.cit.aet.hephaestus.reviews.handler.ReviewCompletion;
import de.tum.cit.aet.hephaestus.reviews.spi.AfterReview;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Ends the feedback phase when the observations are complete and writing is unavailable. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewSavedObservations {

    private final AfterReview feedback;
    private final ResultAdmissionService admission;
    private final AttemptCopyReceipts copies;
    private final ReviewCompletion completion;
    private final ReviewEnd end;

    /** A later capture might omit a writer whose words a saved observation still holds. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean writerRefusesAi(ReviewJob job) {
        copies.holdCopyAdmission();
        var attempt = new AdmissionIdentity(job.getId(), job.getWorkspaceId(), job.getAttempt(), job.getRunId());
        copies.adoptWriters(attempt, completion.savedCopies(job));
        return copies.writerRefusesAiHeld(job.getId(), job.getWorkspaceId(), job.getAttempt());
    }

    void seal(ReviewJob job, AgentRunFence fence, ReviewStopReason cause) {
        var attempt = new AdmissionIdentity(job.getId(), job.getWorkspaceId(), job.getAttempt(), fence.runId());
        // At the retry limit, settlement records a writing failure for the sealed observations.
        if (cause != ReviewStopReason.TIMED_OUT) feedback.modelUnavailable(job.getWorkspaceId(), job.getReviewId());
        if (!admission.sealIfComplete(attempt)) throw new AdmissionConflictException();
    }

    /** Closes an active feedback claim when a captured writer withdraws permission. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void finish(AdmissionIdentity attempt, AgentRunFence fence) {
        copies.holdCopyAdmission();
        var job = admission.ownedJob(attempt);
        if (!ReviewSandboxBinding.feedback(job.getConfigSnapshot()) || job.inputsErased())
            throw new ResultAdmissionService.StaleAttemptException();
        seal(job, fence, ReviewStopReason.MODEL_UNAVAILABLE);
        end.recordExecution(job);
        end.complete(job, fence);
    }
}
