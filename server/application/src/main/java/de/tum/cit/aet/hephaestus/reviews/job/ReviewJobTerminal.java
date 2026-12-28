package de.tum.cit.aet.hephaestus.reviews.job;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunStopReason;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.StaleRunException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeRole;
import de.tum.cit.aet.hephaestus.reviews.spi.ProcessingStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/**
 * The terminal writes of a review attempt, in the caller's transaction: whoever ends the attempt, the worker or the
 * sandbox's own end, ends it the same way. Each write is fenced on the attempt's run, so a late write cannot end an
 * attempt that was requeued since, and the run ends with its job.
 */
@Component
@ConditionalOnAgentRuntime
@ConditionalOnBooleanProperty(RuntimeRole.AGENT_ENABLED_PROPERTY)
@NamedInterface(name = "jobs", propagate = false)
@RequiredArgsConstructor
public class ReviewJobTerminal {

    private final ReviewJobRepository jobs;
    private final AgentRuns runs;
    private final ApplicationEventPublisher events;

    /** Moves the attempt's job to a terminal status and ends its run; 0 when the attempt no longer owns the job. */
    @Transactional(propagation = Propagation.MANDATORY)
    public int transition(UUID jobId, AgentRunFence fence, ReviewJobStatus status, Instant at, @Nullable String error) {
        return end(jobId, fence, status, at, error);
    }

    /**
     * Ends the attempt that reached its deadline. After the commit, the mentor releases what the review kept for its
     * composition. False when the attempt no longer owns the job.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean timedOut(UUID jobId, AgentRunFence fence) {
        if (end(jobId, fence, ReviewJobStatus.TIMED_OUT, Instant.now(), "The review reached its deadline.") == 0)
            return false;
        events.publishEvent(new CompositionAttemptEnded(fence.workspaceId(), jobId));
        return true;
    }

    /** Ends the attempt refused for {@code outcome}, with its run. 0 when the attempt no longer owns the job. */
    @Transactional(propagation = Propagation.MANDATORY)
    public int refuse(UUID jobId, AgentRunFence fence, RefusalOutcome outcome, @Nullable JsonNode details) {
        int updated = jobs.transitionToRefused(
                jobId, fence.runId(), ReviewRunKind.attempt(fence.epoch()), Instant.now(), outcome, details);
        if (updated > 0) {
            endRun(runs, fence, ReviewJobStatus.FAILED);
            closeCalls(fence.workspaceId(), jobId);
        }
        return updated;
    }

    private int end(UUID jobId, AgentRunFence fence, ReviewJobStatus status, Instant at, @Nullable String error) {
        int updated = jobs.transitionStatusOwnedBy(
                jobId, status, at, error, fence.runId(), ReviewRunKind.attempt(fence.epoch()));
        if (updated > 0) {
            endRun(runs, fence, status);
            closeCalls(fence.workspaceId(), jobId);
        }
        return updated;
    }

    private void closeCalls(long workspaceId, UUID jobId) {
        var counts = jobs.closeCalls(workspaceId, jobId);
        if (!counts.isEmpty()) events.publishEvent(new ReviewJobTelemetry.StoppedCalls(workspaceId, counts));
    }

    /** The terminal job and run agree, or their transaction rolls back together. */
    static void endRun(AgentRuns runs, AgentRunFence fence, ReviewJobStatus status) {
        if (runs.end(fence, endReason(status)) == AgentRuns.EndOutcome.STALE) throw new StaleRunException(fence);
    }

    /** The one mapping for a review holder's terminal result. Reaper reasons retain their machinery diagnosis. */
    static AgentRunStopReason endReason(ReviewJobStatus status) {
        return switch (status) {
            case COMPLETED -> AgentRunStopReason.COMPLETED;
            case FAILED -> AgentRunStopReason.FAILED;
            case TIMED_OUT -> AgentRunStopReason.DEADLINE;
            case CANCELLED -> AgentRunStopReason.CANCELLED;
            case QUEUED, RUNNING -> throw new IllegalArgumentException("An unfinished review cannot end its run");
        };
    }

    /**
     * Ends the composition attempt and settles its open model calls. If closing could not record every decision,
     * settlement keeps the admitted results and closes the review as composition-unconfirmed. Otherwise the job
     * completes.
     * After the commit, the mentor releases what the review kept for its composition.
     *
     * @return false when the attempt no longer owns the job
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean completeComposed(UUID jobId, AgentRunFence fence) {
        var job = jobs.findById(jobId);
        ReviewJobStatus status = job.filter(ReviewJob::compositionUnrecorded).isPresent()
                ? ReviewJobStatus.FAILED
                : ReviewJobStatus.COMPLETED;
        if (end(jobId, fence, status, Instant.now(), null) == 0) return false;
        ReviewJob completed = jobs.findById(jobId).orElseThrow();
        if (status == ReviewJobStatus.COMPLETED) completed.setProcessingStatus(ProcessingStatus.PENDING);
        jobs.saveAndFlush(completed);
        events.publishEvent(new CompositionAttemptEnded(completed.getWorkspaceId(), completed.getId()));
        return true;
    }
}
