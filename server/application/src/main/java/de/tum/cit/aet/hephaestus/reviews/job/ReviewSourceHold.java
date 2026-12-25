package de.tum.cit.aet.hephaestus.reviews.job;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunHold;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunRef;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStart;
import java.time.Duration;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The wait of a review or a composition whose tool refuses this server's access to the work for now. The dispatch asks
 * before it starts a sandbox. The claim asks again, because the refusal can start while the sandbox starts.
 */
@Component
@ConditionalOnAgentRuntime
@RequiredArgsConstructor
class ReviewSourceHold {
    private static final Logger log = LoggerFactory.getLogger(ReviewSourceHold.class);

    static final Duration INTERVAL = Duration.ofHours(1);

    /** After this age a review no longer waits, and its attempts bound it. */
    private static final Duration MAX_JOB_AGE = Duration.ofDays(7);

    private final ReviewJobRepository jobs;
    private final ReviewStart reviewStart;
    private final AgentRuns runs;

    /** Holds the due run for {@link #INTERVAL} when its review waits; it spends no attempt. */
    @Transactional
    public boolean hold(AgentRunRef run) {
        var waiting = jobs.findByRunIdAndWorkspaceId(run.id(), run.workspaceId())
                .filter(job -> job.getStatus() == ReviewJobStatus.QUEUED && waits(job, reviewStart));
        waiting.ifPresent(job -> runs.hold(run, AgentRunHold.SOURCE, INTERVAL));
        return waiting.isPresent();
    }

    static boolean waits(ReviewJob job, ReviewStart reviewStart) {
        if (job.getSubmittedAt() != null
                && Duration.between(job.getSubmittedAt(), Instant.now()).compareTo(MAX_JOB_AGE) > 0) return false;
        if (!reviewStart.waitsForSource(job.getWorkspaceId(), job.getInput().itemId())) return false;
        log.info(
                "Holding review: the tool refuses access to the work: jobId={}, workspaceId={}, retryIn={}",
                job.getId(),
                job.getWorkspaceId(),
                INTERVAL);
        return true;
    }
}
