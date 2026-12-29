package de.tum.cit.aet.hephaestus.reviews.job;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunStopReason;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.StaleRunException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Ends an attempt whose practices are all saved or ended, under the attempt's fence. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewEnd {
    private final ReviewJobRepository jobs;
    private final AgentRuns runs;
    private final ReviewRunKind reviewRuns;
    private final ReviewJobAssignments assignments;
    private final ReviewJobTelemetry telemetry;

    /** The time from the attempt's start to the last request of its sandbox. */
    public void recordExecution(ReviewJob job) {
        telemetry.executed(job);
    }

    /**
     * Hands the admitted review on to the run that composes its feedback. A review that composes none completes, and so
     * does one that holds no result.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void complete(ReviewJob job, AgentRunFence fence) {
        if (reviewRuns.composes(job) && assignments.hasSavedResults(job)) {
            if (reviewRuns.continueToCompose(job.getId(), fence).isEmpty()) throw new StaleRunException(fence);
            return;
        }
        job.completeHandedOff(Instant.now());
        jobs.saveAndFlush(job);
        if (runs.end(fence, AgentRunStopReason.COMPLETED) == AgentRuns.EndOutcome.STALE)
            throw new StaleRunException(fence);
    }
}
