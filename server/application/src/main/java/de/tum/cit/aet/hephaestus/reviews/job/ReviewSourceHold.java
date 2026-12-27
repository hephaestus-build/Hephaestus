package de.tum.cit.aet.hephaestus.reviews.job;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunHold;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunRef;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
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
 * The wait of a review or a composition whose tool refuses this server's access to the work for now, and of a review
 * whose tool its provider paused. The dispatch asks before it starts a sandbox. The claim asks again, because the
 * refusal can start while the sandbox starts.
 */
@Component
@ConditionalOnAgentRuntime
@RequiredArgsConstructor
class ReviewSourceHold {
    private static final Logger log = LoggerFactory.getLogger(ReviewSourceHold.class);

    static final Duration INTERVAL = Duration.ofHours(1);

    /** After this age a review no longer waits for a refusal of its own work, and its attempts bound it. */
    private static final Duration MAX_JOB_AGE = Duration.ofDays(7);

    private final ReviewJobRepository jobs;
    private final ReviewStart reviewStart;
    private final AgentRuns runs;

    /**
     * Holds the due run for {@link #INTERVAL} when its review waits; it spends no attempt. Work that the tool refuses is
     * not kept while the review waits.
     */
    @Transactional
    public boolean hold(AgentRunRef run) {
        var job = jobs.findByRunIdAndWorkspaceId(run.id(), run.workspaceId())
                .filter(queued -> queued.getStatus() == ReviewJobStatus.QUEUED)
                .orElse(null);
        var reason = job == null ? null : reason(job, reviewStart);
        if (job == null || reason == null) return false;
        if (runs.hold(run, reason, INTERVAL) && reason == AgentRunHold.SOURCE) {
            jobs.deleteCapturedWork(job.getWorkspaceId(), job.getId());
            jobs.clearStepsWithoutResult(job.getWorkspaceId(), job.getId());
        }
        return true;
    }

    /** Why the job waits now, or null when it runs. */
    static @Nullable AgentRunHold reason(ReviewJob job, ReviewStart reviewStart) {
        var wait = reviewStart.sourceWait(job.getWorkspaceId(), job.getInput().itemId());
        if (wait == null) return null;
        boolean paused = wait == SourceWait.PAUSED;
        if (paused) {
            // A composition reads only what this server stores, and its copy on the work waits in the outbox.
            if (ResultAdmissionService.isContinuation(job)) return null;
        } else if (job.getSubmittedAt() != null
                && Duration.between(job.getSubmittedAt(), Instant.now()).compareTo(MAX_JOB_AGE) > 0) return null;
        log.info(
                "Holding review: {}: jobId={}, workspaceId={}, retryIn={}",
                paused ? "the provider paused access to the tool" : "the tool refuses access to the work",
                job.getId(),
                job.getWorkspaceId(),
                INTERVAL);
        return paused ? AgentRunHold.SOURCE_PAUSED : AgentRunHold.SOURCE;
    }
}
