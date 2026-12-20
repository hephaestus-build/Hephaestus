package de.tum.cit.aet.hephaestus.reviews.agent.job;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunStopReason;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.StaleRunException;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.core.runtime.RuntimeRole;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ProcessingStatus;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewJobStatus;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.MissingNode;

/**
 * The terminal writes of a review attempt, in the caller's transaction: whoever ends the attempt, the worker or the
 * sandbox's own end, ends it the same way. Each write is fenced on the attempt's run, so a late write cannot end an
 * attempt that was requeued since, and the run ends with its job.
 */
@Component
@ConditionalOnAgentRuntime
@ConditionalOnBooleanProperty(RuntimeRole.AGENT_ENABLED_PROPERTY)
@NamedInterface(name = "jobs", propagate = false)
public class ReviewJobTerminal {

    private static final Logger log = LoggerFactory.getLogger(ReviewJobTerminal.class);

    /**
     * The key of a job's output under which a measuring attempt that handed its admitted review on records how its
     * measurement ended, when it did not complete: {@code {"status": "TIMED_OUT", "error": "..."}}.
     */
    public static final String MEASURED = "measured";

    private final ReviewJobRepository jobs;
    private final AgentRuns runs;
    private final @Nullable KeptCompositionInputs continuation;
    private final ApplicationEventPublisher events;

    /**
     * @param continuation absent where this process captures no work, so a composition keeps no inputs
     */
    @Autowired
    public ReviewJobTerminal(
            ReviewJobRepository jobs,
            AgentRuns runs,
            ObjectProvider<KeptCompositionInputs> continuation,
            ApplicationEventPublisher events) {
        this(jobs, runs, continuation.getIfAvailable(), events);
    }

    ReviewJobTerminal(
            ReviewJobRepository jobs,
            AgentRuns runs,
            @Nullable KeptCompositionInputs continuation,
            ApplicationEventPublisher events) {
        this.jobs = jobs;
        this.runs = runs;
        this.continuation = continuation;
        this.events = events;
    }

    /** Moves the attempt's job to a terminal status and ends its run; 0 when the attempt no longer owns the job. */
    @Transactional(propagation = Propagation.MANDATORY)
    public int transition(UUID jobId, AgentRunFence fence, ReviewJobStatus status, Instant at, @Nullable String error) {
        return end(jobId, fence, status, at, error);
    }

    /** Ends the attempt refused, with its run; {@code output} says why. 0 when the attempt no longer owns the job. */
    @Transactional(propagation = Propagation.MANDATORY)
    public int refuse(UUID jobId, AgentRunFence fence, JsonNode output) {
        int updated = jobs.transitionToRefused(
                jobId, fence.runId(), ReviewRunKind.attempt(fence.epoch()), Instant.now(), output);
        if (updated > 0) endRun(runs, fence, ReviewJobStatus.FAILED);
        return updated;
    }

    private int end(UUID jobId, AgentRunFence fence, ReviewJobStatus status, Instant at, @Nullable String error) {
        int updated = jobs.transitionStatusOwnedBy(
                jobId, status, at, error, fence.runId(), ReviewRunKind.attempt(fence.epoch()));
        if (updated > 0) endRun(runs, fence, status);
        return updated;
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
     * keeps what its measuring attempt recorded under {@link #MEASURED}.
     * After the commit, the mentor releases what the review kept for its composition.
     *
     * @return false when the attempt no longer owns the job
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean completeComposed(UUID jobId, AgentRunFence fence) {
        var job = jobs.findById(jobId);
        JsonNode measured = job.map(ReviewJob::getOutput)
                .map(output -> output.path(MEASURED))
                .orElse(MissingNode.getInstance());
        ReviewJobStatus status = job.filter(ReviewJob::compositionUnrecorded).isPresent()
                ? ReviewJobStatus.FAILED
                : measured.isObject()
                        ? ReviewJobStatus.valueOf(measured.path("status").asString())
                        : ReviewJobStatus.COMPLETED;
        String error =
                measured.path("error").isString() ? measured.path("error").asString() : null;
        if (end(jobId, fence, status, Instant.now(), error) == 0) return false;
        ReviewJob completed = jobs.findById(jobId).orElseThrow();
        if (status == ReviewJobStatus.COMPLETED) completed.setProcessingStatus(ProcessingStatus.PENDING);
        jobs.saveAndFlush(completed);
        events.publishEvent(new CompositionAttemptEnded(completed.getWorkspaceId(), completed.getId()));
        return true;
    }

    /** Removes the inputs that an admitted review kept for its composition; a failure leaves them to their sweep. */
    public void forgetCompositionInputs(ReviewJob job) {
        KeptCompositionInputs kept = continuation;
        if (kept == null) return;
        try {
            kept.forget(job);
        } catch (RuntimeException e) {
            log.warn("Could not remove original composition inputs: jobId={}", job.getId(), e);
        }
    }
}
