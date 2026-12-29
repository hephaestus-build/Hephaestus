package de.tum.cit.aet.hephaestus.reviews.job;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunHandler;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunHold;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunRef;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunStopReason;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.RunOwner;
import de.tum.cit.aet.hephaestus.agentruns.spi.ReviewAttemptNumber;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewEngines;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStart;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer;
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

/**
 * Review jobs on runs: one run per job, keyed to its review. A job moves with its run in one transaction: queued with
 * queued, running with leased, ended with ended, and the database refuses a commit where they disagree. Requeues and
 * lost leases keep every admitted and saved result and bill the attempt's measured spend before the job moves on.
 */
@Component
@ConditionalOnServerRole
@NamedInterface(name = "jobs", propagate = false)
public class ReviewRunKind implements RunOwner {

    /** How many attempts past the retry limit may withhold what an admitted review still has open. */
    static final int WITHHOLD_ATTEMPTS = 3;

    static final String LOST_AT_LIMIT = "The attempt's holder was lost, and the retry limit is reached.";

    static final String RETRIES_EXHAUSTED =
            "The review's attempts ended without a result more often than its retry limit allows.";

    /** A review that may no longer go on (ADR 0134). It names no cause: some causes are private to one person. */
    static final String AUTHORITY_CHANGED = "Something changed while the review ran, so it stopped.";

    static final String PRACTICES_DISABLED = "Practice reviews were turned off while the review ran, so it stopped.";

    static final String BOARD_REVIEWS_OFF = "Board reviews were turned off while the review ran, so it stopped.";

    private static final Logger log = LoggerFactory.getLogger(ReviewRunKind.class);

    private final ReviewJobRepository jobs;
    private final AgentRuns runs;
    private final ReviewJobAssignments assignments;
    private final AttemptCopyReceipts receipts;
    private final ReviewStart reviewStart;
    private final ReviewEngines engines;
    private final ReviewJobLifecycleService lifecycle;
    private final ReviewPermission permission;
    private final ReviewSavedObservations observations;

    ReviewRunKind(
            ReviewJobRepository jobs,
            AgentRuns runs,
            ReviewJobAssignments assignments,
            AttemptCopyReceipts receipts,
            ReviewStart reviewStart,
            ReviewEngines engines,
            ReviewJobLifecycleService lifecycle,
            ReviewPermission permission,
            ReviewSavedObservations observations) {
        this.jobs = jobs;
        this.runs = runs;
        this.assignments = assignments;
        this.receipts = receipts;
        this.reviewStart = reviewStart;
        this.engines = engines;
        this.lifecycle = lifecycle;
        this.permission = permission;
        this.observations = observations;
    }

    @Override
    public Answer mayGo(AgentRunRef run) {
        return permission.ask(run).answer();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Answer mayGoHeld(AgentRunRef run) {
        return permission.askHeld(run).answer();
    }

    /** Checked before the claim loads the plan or asks anything that can hold the review. */
    boolean rejectOtherEngine(ReviewJob job, AgentRunFence fence) {
        if (ResultAdmissionService.isAdmitted(job)) return false;
        var check = engines.check(job.getWorkspaceId(), job.getReviewId());
        if (check == ReviewEngines.Check.BUSY) runs.defer(fence, AgentRuns.Deferral.LOCKED);
        return check != ReviewEngines.Check.SAME;
    }

    boolean writerRefusesAi(ReviewJob job) {
        return observations.writerRefusesAi(job);
    }

    void sealSaved(ReviewJob job, AgentRunFence fence, ReviewStopReason cause) {
        job.start(Instant.now());
        job.setCallPoolId(null);
        jobs.save(job);
        observations.seal(job, fence, cause);
        job.complete(Instant.now());
        jobs.save(job);
    }

    /** The claim epoch of a review attempt ({@link ReviewAttemptNumber}). */
    public static int epoch(int attempt) {
        return ReviewAttemptNumber.toEpoch(attempt);
    }

    /** The review attempt that the claim numbered {@code epoch} runs ({@link ReviewAttemptNumber}). */
    public static int attempt(int epoch) {
        return ReviewAttemptNumber.ofEpoch(epoch);
    }

    /** How many attempts of the job spent a retry, as its run counts them. */
    private int spentAttempts(ReviewJob job) {
        return runs.requireFacts(job.run()).spentAttempts();
    }

    /** Whether the provider paused the tool of the work, so an attempt could not read it. */
    public boolean toolPaused(ReviewJob job) {
        return reviewStart.sourceWait(job.getWorkspaceId(), job.getInput().itemId()) == ReviewStart.SourceWait.PAUSED;
    }

    /** The subject of a review's runs: one review runs one attempt at a time. */
    public static String subject(UUID reviewId) {
        return "review:" + reviewId;
    }

    @Override
    public AgentRunKind kind() {
        return AgentRunKind.REVIEW;
    }

    /**
     * Past the retry limit, a lost attempt still goes back to the queue a few times: its claim then
     * withholds what the review has open, or fails it with {@link #RETRIES_EXHAUSTED}.
     */
    @Override
    public int retries() {
        return runs.capacity().reviewRetries() + WITHHOLD_ATTEMPTS;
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
        if (job == null || (job.getStatus() != ReviewJobStatus.QUEUED && job.getStatus() != ReviewJobStatus.RUNNING))
            return false;
        if (job.inputsErased()) {
            lifecycle.cancelIfActive(job.getWorkspaceId(), job.getId(), ReviewJobCancellationReason.PERSON_DATA_ERASED);
            return true;
        }
        return !ResultAdmissionService.isAdmitted(job)
                && spentAttempts(job) >= runs.capacity().reviewRetries()
                && engines.check(job.getWorkspaceId(), job.getReviewId()) == ReviewEngines.Check.ENDED;
    }

    /**
     * The job goes back to the queue, unless the lost lease spent its last retry: then the review fails now, and its
     * run ends with it. The reaper's write settles the lost claim's open calls.
     */
    @Override
    public LossOutcome lost(AgentRunFence lost) {
        ReviewJob job = jobs.lockByRun(lost.runId(), lost.workspaceId())
                .filter(found -> found.isHeldBy(lost))
                .orElse(null);
        if (job == null) return new Requeue();
        var charge = job.progressed() ? AgentRuns.Charge.FREE : AgentRuns.Charge.SPEND;
        int spent = spentAttempts(job) + (charge == AgentRuns.Charge.SPEND ? 1 : 0);
        if (!ResultAdmissionService.isAdmitted(job)
                && !assignments.hasSavedResults(job)
                && spent > runs.capacity().reviewRetries()) {
            jobs.transitionStatusOwnedBy(
                    job.getId(), ReviewJobStatus.FAILED, Instant.now(), LOST_AT_LIMIT, lost.runId(), job.getAttempt());
            log.info("Review attempt lost its lease at the retry limit, so the review fails: jobId={}", job.getId());
            return new AgentRunHandler.End();
        }
        jobs.requeueRunning(job.getId(), lost.runId(), job.getAttempt());
        reviewStart.requeue(job.getWorkspaceId(), job.getReviewId());
        log.info("Review attempt lost its lease and is queued again: jobId={}", job.getId());
        return new Requeue(charge);
    }

    /** Records what the workspace turned off, because an admin did that for everybody. Any other cause stays unnamed. */
    @Override
    public void refused(AgentRunRef run, int lastEpoch, ServingAnswer.@Nullable EndReason cause) {
        ReviewJob job = jobs.lockByRun(run.id(), run.workspaceId()).orElse(null);
        if (job == null) return;
        // AgentRunAuthority checks the claim under this lock first; this keeps the job unchanged if the domain ever
        // reaches here for a job that no longer holds the run.
        if (!run.id().equals(job.getRunId())
                || (job.getStatus() != ReviewJobStatus.RUNNING && job.getStatus() != ReviewJobStatus.QUEUED)) return;
        var now = Instant.now();
        boolean erased = job.inputsErased()
                || cause == ServingAnswer.EndReason.PERSON_GONE
                || cause == ServingAnswer.EndReason.WORKSPACE_GONE;
        boolean unattributed = cause == ServingAnswer.EndReason.UNATTRIBUTED;
        if (unattributed || (erased && (ResultAdmissionService.isAdmitted(job) || assignments.hasSavedResults(job)))) {
            job.dropReport(RefusalOutcome.AUTHORITY_CHANGED);
            job.cancel(
                    unattributed
                            ? ReviewJobCancellationReason.PERSON_ATTRIBUTION_UNKNOWN
                            : ReviewJobCancellationReason.PERSON_DATA_ERASED,
                    AUTHORITY_CHANGED,
                    now);
            jobs.saveAndFlush(job);
            jobs.clearSteps(job.getWorkspaceId(), new UUID[] {job.getReviewId()});
            return;
        }
        var outcome = cause == ServingAnswer.EndReason.SWITCHED_OFF
                ? RefusalOutcome.PRACTICES_DISABLED
                : cause == ServingAnswer.EndReason.BOARD_REVIEWS_OFF
                        ? RefusalOutcome.BOARD_REVIEWS_OFF
                        : RefusalOutcome.AUTHORITY_CHANGED;
        // Settlement reads the outcome: the review stops for it, and its admitted results stay.
        jobs.failForAuthority(
                job.getId(),
                run.workspaceId(),
                run.id(),
                now,
                switch (outcome) {
                    case PRACTICES_DISABLED -> PRACTICES_DISABLED;
                    case BOARD_REVIEWS_OFF -> BOARD_REVIEWS_OFF;
                    default -> AUTHORITY_CHANGED;
                },
                outcome);
        jobs.clearSteps(job.getWorkspaceId(), new UUID[] {job.getReviewId()});
        log.info("Review run ended because it may no longer go on: jobId={}, outcome={}", job.getId(), outcome);
    }

    @Override
    public void ended(AgentRunRef run, int lastEpoch, AgentRunStopReason reason) {
        if (reason == AgentRunStopReason.AUTHORITY_CHANGED) {
            refused(run, lastEpoch, null);
            return;
        }
        ReviewJob job = jobs.lockByRun(run.id(), run.workspaceId()).orElse(null);
        if (job == null) return;
        Instant now = Instant.now();
        boolean queued = job.getStatus() == ReviewJobStatus.QUEUED;
        if (queued && !ResultAdmissionService.isAdmitted(job)) {
            jobs.transitionStatus(
                    job.getId(),
                    ReviewJobStatus.FAILED,
                    now,
                    RunnerEnd.retriesExhausted(job, spentAttempts(job)),
                    Set.of(ReviewJobStatus.QUEUED));
            return;
        }
        if (!queued && !job.isHeldBy(run.id(), attempt(lastEpoch))) return;

        if (ResultAdmissionService.isAdmitted(job)) {
            job.complete(now);
            jobs.saveAndFlush(job);
            return;
        }
        jobs.transitionStatusOwnedBy(
                job.getId(), ReviewJobStatus.FAILED, now, RETRIES_EXHAUSTED, run.id(), attempt(lastEpoch));
        log.info("Review run ended without its holder: jobId={}, reason={}", job.getId(), reason);
    }

    /**
     * Hands the running attempt back to the queue for its next one, keeping what it saved. A charged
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
        if (job == null || !job.isHeldBy(fence)) return false;
        if (jobs.requeueRunning(jobId, fence.runId(), attempt(fence.epoch())) == 0) return false;
        reviewStart.requeue(job.getWorkspaceId(), job.getReviewId());
        Duration wait = charge == AgentRuns.Charge.SPEND ? AgentRuns.backoff(spentAttempts(job) + 1) : delay;
        if (!runs.requeue(fence, charge, wait, hold))
            throw new IllegalStateException("The attempt's run moved under its lock");
        return true;
    }

    /**
     * Whether a running job that is not admitted may spend one more retry: one more than the limit for a review with
     * saved results, whose next attempt only seals and withholds them.
     */
    boolean mayRetry(ReviewJob job) {
        if (ResultAdmissionService.isAdmitted(job)) return false;
        return spentAttempts(job) < runs.capacity().reviewRetries() + (assignments.hasSavedResults(job) ? 1 : 0);
    }
}
