package de.tum.cit.aet.hephaestus.mentor.agent.job;

import de.tum.cit.aet.hephaestus.agentruns.AgentCapacityProperties;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunRef;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.agent.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.agent.job.ReviewCompositionBasis;
import de.tum.cit.aet.hephaestus.reviews.agent.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.FeedbackProducer;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewProducerPin;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewStart;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Resumes a completed review's composition when its feedback repair wakes it. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewCompositionResume {
    private final AttemptCopyReceipts receipts;
    private final ReviewJobRepository jobs;
    private final ReviewProducerPin pins;
    private final AgentCapacityProperties capacity;
    private final AgentRuns runs;
    private final ReviewStart reviewStart;

    /**
     * Queues the composition of a completed review again when delivery proof can resume it: on a new run that
     * continues the ended one, so its attempts keep their own numbers.
     *
     * @return whether a composition was queued
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean resumeComposition(long workspaceId, UUID reviewId) {
        receipts.holdCopyAdmission();
        if (jobs.lockParentByReview(workspaceId, reviewId).isEmpty()) return false;
        // A job that sealed before the pin existed is LEGACY, but a later seal can pin another producer on the review:
        // its composition then never resumes, so the review never gets both kinds of feedback.
        if (pins.pinned(workspaceId, reviewId)
                .filter(pinned -> pinned != FeedbackProducer.LEGACY)
                .isPresent()) return false;
        var resumable = jobs.lockResumableComposition(workspaceId, reviewId, capacity.reviewRetries())
                .orElse(null);
        if (resumable == null) return false;
        AgentRunRef ended = new AgentRunRef(resumable.getRunId(), workspaceId);
        // A review that composed on its review run, before composition had a run of its own, resumes on one. That run
        // ended COMPLETED long ago and does not change, so it is resumed work like any other, not a hand-off.
        // A repair is new work, requested now: it runs under the access of now, not of the review that it resumes.
        AgentRunRef next = runs.resume(
                ended, resumable.getEpoch(), AgentRunKind.REVIEW_COMPOSE, null, ReviewCompositionBasis.RETENTION);
        jobs.queueOnRun(resumable.getId(), workspaceId, next.id());
        reviewStart.requeue(workspaceId, reviewId);
        runs.retire(ended);
        return true;
    }
}
