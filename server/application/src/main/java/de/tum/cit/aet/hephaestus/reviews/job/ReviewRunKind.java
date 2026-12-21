package de.tum.cit.aet.hephaestus.reviews.job;

import de.tum.cit.aet.hephaestus.agentruns.AgentCapacityProperties;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunBand;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunHandler;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunHold;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunRef;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunStopReason;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.spi.ReviewAttemptNumber;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStart;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * Review jobs on runs: one run per job, keyed to its review. A job moves with its run in one transaction: queued with
 * queued, running with leased, ended with ended, and the database refuses a commit where they disagree. Requeues and
 * lost leases keep every admitted and staged result and bill the attempt's measured spend before the job moves on.
 */
@Component
@ConditionalOnServerRole
@NamedInterface(name = "jobs", propagate = false)
public class ReviewRunKind implements AgentRunHandler {

    /** How many attempts past the retry limit may withhold what an admitted review still has open. */
    static final int WITHHOLD_ATTEMPTS = 3;

    static final String LOST_AT_LIMIT = "The attempt's holder was lost, and the retry limit is reached.";

    static final String RETRIES_EXHAUSTED =
            "The review's attempts ended without a result more often than its retry limit allows.";

    /** A review whose workspace authority narrowed while it ran (ADR 0134). */
    static final String AUTHORITY_CHANGED = "Access to the workspace changed while the review ran, so it stopped.";

    private static final Logger log = LoggerFactory.getLogger(ReviewRunKind.class);

    private final ReviewJobRepository jobs;
    private final AgentRuns runs;
    private final AgentCapacityProperties capacity;
    private final ReviewJobAssignments assignments;
    private final AttemptCopyReceipts receipts;
    private final ObjectMapper mapper;
    private final ReviewStart reviewStart;
    private final ReviewJobLifecycleService lifecycle;

    ReviewRunKind(
            ReviewJobRepository jobs,
            AgentRuns runs,
            AgentCapacityProperties capacity,
            ReviewJobAssignments assignments,
            AttemptCopyReceipts receipts,
            ObjectMapper mapper,
            ReviewStart reviewStart,
            ReviewJobLifecycleService lifecycle) {
        this.jobs = jobs;
        this.runs = runs;
        this.capacity = capacity;
        this.assignments = assignments;
        this.receipts = receipts;
        this.mapper = mapper;
        this.reviewStart = reviewStart;
        this.lifecycle = lifecycle;
    }

    /** The band of a review's model calls: scheduled and backfilled reviews wait behind the ones that work or a person started. */
    public static AgentRunBand band(ReviewOrigin origin) {
        return switch (origin) {
            case SCHEDULE, BACKFILL -> AgentRunBand.BACKGROUND;
            case EVENT, REQUEST, TRIAL -> AgentRunBand.BATCH;
        };
    }

    /** The claim epoch of a review attempt ({@link ReviewAttemptNumber}). */
    public static int epoch(int attempt) {
        return ReviewAttemptNumber.toEpoch(attempt);
    }

    /** The review attempt that the claim numbered {@code epoch} runs ({@link ReviewAttemptNumber}). */
    public static int attempt(int epoch) {
        return ReviewAttemptNumber.ofEpoch(epoch);
    }

    /**
     * The job's attempt number in SQL, over its run {@code r}: the attempt that runs or ran last, or, while the run
     * waits, the number its next claim takes.
     */
    public static final String ATTEMPT_OF_RUN =
            "(CASE WHEN r.state = 'QUEUED' THEN r.lease_epoch ELSE r.lease_epoch - 1 END)";

    /** The subject of a review's runs: one review runs one attempt at a time. */
    public static String subject(UUID reviewId) {
        return "review:" + reviewId;
    }

    @Override
    public AgentRunKind kind() {
        return AgentRunKind.REVIEW;
    }

    /**
     * Past the retry limit, a lost attempt still goes back to the queue a few times: its claim then only seals and
     * withholds what the review has open, or fails it with {@link #RETRIES_EXHAUSTED}.
     */
    @Override
    public int retries() {
        return capacity.reviewRetries() + WITHHOLD_ATTEMPTS;
    }

    /** The copy fence, then the review, then its job, as every recovery, claim and admission takes them. */
    @Override
    public void lock(AgentRunRef run) {
        receipts.holdCopyAdmission();
        jobs.lockParentByRun(run.id(), run.workspaceId());
        jobs.lockByRun(run.id(), run.workspaceId());
    }

    @Override
    @Transactional
    public boolean cancelInvalidatedRun(AgentRunRef run) {
        var job = jobs.lockByRun(run.id(), run.workspaceId()).orElse(null);
        if (job == null || !job.inputsErased()) return false;
        if (job.getStatus() != ReviewJobStatus.QUEUED && job.getStatus() != ReviewJobStatus.RUNNING) return false;
        lifecycle.cancelIfActive(job.getWorkspaceId(), job.getId(), ReviewJobCancellationReason.PERSON_DATA_ERASED);
        return true;
    }

    /**
     * The job goes back to the queue, unless the lost lease spent its last retry: then the review fails now, and its
     * run ends with it. The reaper's write settles the lost claim's open calls.
     */
    @Override
    public LossOutcome lost(AgentRunFence lost) {
        ReviewJob job = jobs.lockByRun(lost.runId(), lost.workspaceId())
                .filter(found -> holds(found, lost))
                .orElse(null);
        if (job == null) return new Requeue();
        // The lost lease spends one retry, which the run counts once the reaper writes it.
        int spent = job.spentAttempts() + 1;
        if (!ResultAdmissionService.isAdmitted(job)
                && spent > capacity.reviewRetries() + (assignments.hasStaged(job) ? 1 : 0)) {
            jobs.transitionStatusOwnedBy(
                    job.getId(), ReviewJobStatus.FAILED, Instant.now(), LOST_AT_LIMIT, lost.runId(), job.getAttempt());
            log.info("Review attempt lost its lease at the retry limit, so the review fails: jobId={}", job.getId());
            return new End();
        }
        jobs.requeueRunning(job.getId(), lost.runId(), job.getAttempt());
        reviewStart.requeue(job.getWorkspaceId(), job.getReviewId());
        log.info("Review attempt lost its lease and is queued again: jobId={}", job.getId());
        return new Requeue();
    }

    @Override
    public void ended(AgentRunRef run, int lastEpoch, AgentRunStopReason reason) {
        ReviewJob job = jobs.lockByRun(run.id(), run.workspaceId()).orElse(null);
        if (job == null) return;
        Instant now = Instant.now();
        if (reason == AgentRunStopReason.AUTHORITY_CHANGED) {
            // AgentRunAuthority checks the claim under this lock first; this keeps the job unchanged if the domain ever
            // reaches here for a job that no longer holds the run.
            if (!run.id().equals(job.getRunId())
                    || (job.getStatus() != ReviewJobStatus.RUNNING && job.getStatus() != ReviewJobStatus.QUEUED))
                return;
            // Settlement reads the outcome: the review stops for its access, and its admitted results stay.
            jobs.failForAuthority(
                    job.getId(),
                    run.workspaceId(),
                    run.id(),
                    now,
                    AUTHORITY_CHANGED,
                    mapper.createObjectNode().put("outcome", RefusalOutcome.AUTHORITY_CHANGED.name()));
            log.info("Review run ended because its access narrowed: jobId={}", job.getId());
            return;
        }
        boolean queued = job.getStatus() == ReviewJobStatus.QUEUED;
        if (queued && !ResultAdmissionService.isAdmitted(job)) {
            jobs.transitionStatus(
                    job.getId(),
                    ReviewJobStatus.FAILED,
                    now,
                    RunnerEnd.retriesExhausted(job),
                    Set.of(ReviewJobStatus.QUEUED));
            return;
        }
        if (!queued && (job.getStatus() != ReviewJobStatus.RUNNING || job.getAttempt() != attempt(lastEpoch))) return;

        if (ResultAdmissionService.isAdmitted(job)) {
            // Its seal was its last step: nothing was due after it, so no destination stays unconfirmed.
            job.completeHandedOff(now);
            jobs.saveAndFlush(job);
            log.info(
                    "Review run ended after its seal, so the review completes: jobId={}, reason={}",
                    job.getId(),
                    reason);
            return;
        }
        jobs.transitionStatusOwnedBy(
                job.getId(), ReviewJobStatus.FAILED, now, RETRIES_EXHAUSTED, run.id(), attempt(lastEpoch));
        log.info("Review run ended without its holder: jobId={}, reason={}", job.getId(), reason);
    }

    /**
     * Hands the running attempt back to the queue for its next one, keeping what it admitted and staged. A charged
     * requeue spends a retry and waits its backoff; a free one waits {@code delay}.
     *
     * @return whether the attempt still held its job
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean requeue(
            UUID jobId, AgentRunFence fence, AgentRuns.Charge charge, Duration delay, @Nullable AgentRunHold hold) {
        receipts.holdCopyAdmission();
        jobs.lockParentOfJob(jobId);
        ReviewJob job = jobs.lockById(jobId).orElse(null);
        if (job == null || !holds(job, fence)) return false;
        if (jobs.requeueRunning(jobId, fence.runId(), attempt(fence.epoch())) == 0) return false;
        reviewStart.requeue(job.getWorkspaceId(), job.getReviewId());
        Duration wait = charge == AgentRuns.Charge.SPEND ? AgentRuns.backoff(job.spentAttempts() + 1) : delay;
        if (!runs.requeue(fence, charge, wait, hold))
            throw new IllegalStateException("The attempt's run moved under its lock");
        return true;
    }

    /** Whether the claim of {@code fence} still runs the job. */
    static boolean holds(ReviewJob job, AgentRunFence fence) {
        return job.getStatus() == ReviewJobStatus.RUNNING
                && job.getRunId().equals(fence.runId())
                && job.getAttempt() == attempt(fence.epoch());
    }

    /**
     * Whether a running job that is not admitted may spend one more retry: one more than the limit for a review with
     * staged results, whose next attempt only seals and withholds them.
     */
    boolean mayRetry(ReviewJob job) {
        if (ResultAdmissionService.isAdmitted(job)) return false;
        return job.spentAttempts() < capacity.reviewRetries() + (assignments.hasStaged(job) ? 1 : 0);
    }

    /**
     * Whether the job spent its retries, including the extra attempt to seal staged results.
     */
    boolean retriesExhausted(ReviewJob job, boolean staged) {
        int limit = capacity.reviewRetries();
        return job.spentAttempts() > limit + (staged ? 1 : 0);
    }
}
