package de.tum.cit.aet.hephaestus.reviews.job;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunHold;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunRef;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.review.SavedTrialInputs;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStart;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStart.SourceWait;
import java.time.Duration;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reviews wait for a temporary refusal or a pause of their source. A composition can continue from stored results
 * during a provider suspension, but a channel pause stops further use of its messages. Trials also wait for access to
 * a saved case or for room in the workspace. Dispatch checks before it starts a sandbox. The claim checks again
 * because the wait can start while the sandbox starts.
 */
@Component
@ConditionalOnAgentRuntime
@RequiredArgsConstructor
class ReviewSourceHold {
    private static final Logger log = LoggerFactory.getLogger(ReviewSourceHold.class);

    static final Duration INTERVAL = Duration.ofHours(1);

    /** A trial of a paused case checks again soon because its deadline is only minutes away. */
    static final Duration TRIAL_INTERVAL = Duration.ofSeconds(30);

    /** After this age a review no longer waits for a refusal of its own work, and its attempts bound it. */
    private static final Duration MAX_JOB_AGE = Duration.ofDays(7);

    private final ReviewJobRepository jobs;
    private final ReviewStart reviewStart;
    private final AgentRuns runs;
    private final ReviewJobAssignments assignments;

    /**
     * Holds the due run for {@link #INTERVAL}, or a trial of a paused case for {@link #TRIAL_INTERVAL}; it spends no attempt.
     * Work that the tool refuses is not kept while the review waits.
     */
    @Transactional
    public boolean hold(AgentRunRef run) {
        var job = jobs.findByRunIdAndWorkspaceId(run.id(), run.workspaceId())
                .filter(queued -> queued.getStatus() == ReviewJobStatus.QUEUED)
                .orElse(null);
        if (job == null) return false;
        // It stays due without a hold, so that it can start as soon as a running trial ends.
        if (assignments.trialWaits(job)) return true;
        if (casePaused(job, assignments)) {
            runs.hold(run, AgentRunHold.SOURCE_PAUSED, TRIAL_INTERVAL);
            return true;
        }
        var reason = reason(job, reviewStart, assignments);
        if (reason == null) return false;
        if (runs.hold(run, reason, INTERVAL) && reason == AgentRunHold.SOURCE) {
            jobs.deleteCapturedWork(job.getWorkspaceId(), job.getId());
            jobs.clearStepsWithoutResult(job.getWorkspaceId(), job.getId());
        }
        return true;
    }

    /** Whether the job is a trial that waits for access to its saved case. */
    static boolean casePaused(ReviewJob job, ReviewJobAssignments assignments) {
        return assignments.caseState(job.getWorkspaceId(), job.getReviewId()) == SavedTrialInputs.State.PAUSED;
    }

    /** Why the job waits now, or null when it runs. */
    static @Nullable AgentRunHold reason(ReviewJob job, ReviewStart reviewStart, ReviewJobAssignments assignments) {
        var wait = reviewStart.sourceWait(job.getWorkspaceId(), job.getInput().itemId());
        // The permission check decides on a saved trial. A live-source hold would defer it for an hour.
        if (wait == null || assignments.savedTrial(job)) return null;
        boolean paused = wait == SourceWait.PAUSED;
        if (paused) {
            // Before the next claim the job can still have the attempt number that admitted its results.
            if (ResultAdmissionService.isAdmitted(job)
                    && assignments.caseState(job.getWorkspaceId(), job.getReviewId())
                            != SavedTrialInputs.State.LIVE_PAUSED) return null;
        } else if (job.getSubmittedAt() != null
                && Duration.between(job.getSubmittedAt(), Instant.now()).compareTo(MAX_JOB_AGE) > 0) return null;
        log.info(
                "Holding review: {}: jobId={}, workspaceId={}, retryIn={}",
                paused ? "access to the source is paused" : "the tool refuses access to the work",
                job.getId(),
                job.getWorkspaceId(),
                INTERVAL);
        return paused ? AgentRunHold.SOURCE_PAUSED : AgentRunHold.SOURCE;
    }
}
