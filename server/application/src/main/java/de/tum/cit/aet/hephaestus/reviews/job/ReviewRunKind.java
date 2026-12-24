package de.tum.cit.aet.hephaestus.reviews.job;

import de.tum.cit.aet.hephaestus.agentruns.AgentCapacityProperties;
import de.tum.cit.aet.hephaestus.agentruns.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunBand;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunHold;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunLease;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunRef;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunStopReason;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.WorkspaceRunHandler;
import de.tum.cit.aet.hephaestus.agentruns.spi.ReviewAttemptNumber;
import de.tum.cit.aet.hephaestus.platform.logging.StructuredLogKeys;
import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.composer.CompositionStop;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.review.PracticeReviewProperties;
import de.tum.cit.aet.hephaestus.reviews.spi.ProcessingStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewFeedbackRepairs;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStart;
import de.tum.cit.aet.hephaestus.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingUse;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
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
public class ReviewRunKind implements WorkspaceRunHandler {

    /** How many attempts past the retry limit may withhold what an admitted review still has open. */
    static final int WITHHOLD_ATTEMPTS = 3;

    private static final Duration COMPOSITION_CLOSE_WINDOW = Duration.ofMinutes(1);

    static final String LOST_AT_LIMIT = "The attempt's holder was lost, and the retry limit is reached.";

    static final String RETRIES_EXHAUSTED =
            "The review's attempts ended without a result more often than its retry limit allows.";

    /** A review that may no longer go on (ADR 0134). It names no cause: some causes are private to one person. */
    static final String AUTHORITY_CHANGED = "Something changed while the review ran, so it stopped.";

    static final String PRACTICES_DISABLED = "Practice reviews were turned off while the review ran, so it stopped.";

    static final String TEAM_AI_NOT_PERMITTED =
            "AI review of team work was turned off while the review ran, so it stopped.";

    private static final Logger log = LoggerFactory.getLogger(ReviewRunKind.class);

    private final ReviewJobRepository jobs;
    private final AgentRuns runs;
    private final AgentCapacityProperties capacity;
    private final PracticeReviewProperties properties;
    private final ReviewJobAssignments assignments;
    private final AttemptCopyReceipts receipts;
    private final ObjectMapper mapper;
    private final ReviewStart reviewStart;
    private final ReviewFeedbackRepairs repairs;
    private final MeterRegistry meters;
    private final ApplicationEventPublisher events;
    private final ReviewJobLifecycleService lifecycle;

    ReviewRunKind(
            ReviewJobRepository jobs,
            AgentRuns runs,
            AgentCapacityProperties capacity,
            PracticeReviewProperties properties,
            ReviewJobAssignments assignments,
            AttemptCopyReceipts receipts,
            ObjectMapper mapper,
            ReviewStart reviewStart,
            ReviewFeedbackRepairs repairs,
            MeterRegistry meters,
            ApplicationEventPublisher events,
            ReviewJobLifecycleService lifecycle) {
        this.jobs = jobs;
        this.runs = runs;
        this.capacity = capacity;
        this.properties = properties;
        this.assignments = assignments;
        this.receipts = receipts;
        this.mapper = mapper;
        this.reviewStart = reviewStart;
        this.repairs = repairs;
        this.meters = meters;
        this.events = events;
        this.lifecycle = lifecycle;
        compositionUnconfirmed(AgentRunStopReason.ATTEMPTS_EXHAUSTED);
        compositionUnconfirmed(AgentRunStopReason.DEADLINE);
    }

    /**
     * Only the people whose work the job reviews. Who started the review does not count: the workspace asked for it. For
     * a private review the person who asked for it counts, and it stops when they leave. Empty for a private review
     * whose requester an erasure removed, so it stops too.
     */
    @Override
    public Optional<Members.Work> work(AgentRunRef run) {
        var rows = jobs.findReviewedPeople(run.id(), run.workspaceId());
        if (rows.isEmpty()) return Optional.empty();
        var review = rows.getFirst();
        var people = rows.stream()
                .map(ReviewJobRepository.ReviewedPerson::getAccountId)
                .filter(Objects::nonNull)
                .collect(Collectors.toUnmodifiableSet());
        Members.Audience audience = review.getAudience() == ReviewAudience.TEAM
                ? new Members.Team()
                : people.isEmpty() ? new Members.Nobody() : new Members.People(people);
        return Optional.of(
                new Members.Work(run.workspaceId(), audience, ServingUse.STARTED_REVIEW, review.getRequestedAt()));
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

    /**
     * Whether an admitted attempt goes on to the run that composes its feedback. A trial never composes (ADR 0118), and
     * neither does a seal that chose another producer than LEGACY (ADR 0160): its producer acts on the sealed review.
     */
    public boolean composes(ReviewJob job) {
        return job.isLegacyProducer() && assignments.kindAndOrigin(job).origin() != ReviewOrigin.TRIAL;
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

    /** Records what the workspace turned off, because an admin did that for everybody. Any other cause stays unnamed. */
    @Override
    public void refused(AgentRunRef run, int lastEpoch, ServingAnswer.@Nullable EndReason cause) {
        ReviewJob job = jobs.lockByRun(run.id(), run.workspaceId()).orElse(null);
        if (job == null) return;
        // AgentRunAuthority checks the claim under this lock first; this keeps the job unchanged if the domain ever
        // reaches here for a job that no longer holds the run.
        if (!run.id().equals(job.getRunId())
                || (job.getStatus() != ReviewJobStatus.RUNNING && job.getStatus() != ReviewJobStatus.QUEUED)) return;
        var outcome = cause == ServingAnswer.EndReason.SWITCHED_OFF
                ? RefusalOutcome.PRACTICES_DISABLED
                : cause == ServingAnswer.EndReason.TEAM_AI_OFF
                        ? RefusalOutcome.TEAM_AI_NOT_PERMITTED
                        : RefusalOutcome.AUTHORITY_CHANGED;
        // Settlement reads the outcome: the review stops for it, and its admitted results stay.
        jobs.failForAuthority(
                job.getId(),
                run.workspaceId(),
                run.id(),
                Instant.now(),
                switch (outcome) {
                    case PRACTICES_DISABLED -> PRACTICES_DISABLED;
                    case TEAM_AI_NOT_PERMITTED -> TEAM_AI_NOT_PERMITTED;
                    default -> AUTHORITY_CHANGED;
                },
                mapper.createObjectNode().put("outcome", outcome.name()));
        // A repair resumes a review that settled already: its review keeps its result, and the feedback that the
        // repair was for stops waiting for it.
        if (job.getProcessingStatus() == ProcessingStatus.DONE)
            repairs.stop(job.getWorkspaceId(), job.getReviewId(), outcome.name());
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
                    RunnerEnd.retriesExhausted(job),
                    Set.of(ReviewJobStatus.QUEUED));
            return;
        }
        if (!queued && (job.getStatus() != ReviewJobStatus.RUNNING || job.getAttempt() != attempt(lastEpoch))) return;

        if (ResultAdmissionService.isAdmitted(job) && !composes(job)) {
            // Its seal was its last step: nothing was due after it, so no destination stays unconfirmed.
            job.completeHandedOff(now);
            jobs.saveAndFlush(job);
            log.info(
                    "Review run ended after its seal, so the review completes: jobId={}, reason={}",
                    job.getId(),
                    reason);
            return;
        }
        if (ResultAdmissionService.isAdmitted(job)) {
            // Its results stay. Settlement closes the review as partial: nothing confirms each destination's decision.
            jobs.failCompositionUnconfirmed(
                    job.getId(),
                    run.id(),
                    job.getAttempt(),
                    now,
                    mapper.createObjectNode().put("outcome", RefusalOutcome.COMPOSITION_UNCONFIRMED.name()));
            // Counted and logged once the reaper's take-back commits; a run that another replica took back rolls this
            // back.
            var counter = compositionUnconfirmed(reason);
            UUID reviewId = job.getReviewId();
            UUID jobId = job.getId();
            TransactionCallbacks.afterCommit(() -> {
                counter.increment();
                log.atWarn()
                        .addKeyValue("event.name", "practice_review.composition.unconfirmed")
                        .addKeyValue(StructuredLogKeys.REVIEW_ID, reviewId)
                        .addKeyValue(StructuredLogKeys.JOB_ID, jobId)
                        .addKeyValue(StructuredLogKeys.RUN_ID, run.id())
                        .addKeyValue("run.stop_reason", reason.name())
                        .log("A review's composition ended without its holder on its last attempt; its results stay");
            });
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

    /**
     * Hands an admitted review from its measuring run on to the run that composes it, in the caller's transaction: the
     * measuring run ends as {@code HANDED_OFF}, which settles its open model calls, and the job waits on a
     * {@code REVIEW_COMPOSE} run that continues it ({@link AgentRuns#continueAs}). The job keeps the ended run as its
     * history. A job hands off once: a job has one measuring run, and its composing runs continue as their own kind.
     * The sandbox of the review drives the composition next.
     *
     * @return the composing run; empty when {@code fence} no longer holds the job
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<AgentRunRef> continueToCompose(UUID jobId, AgentRunFence fence) {
        receipts.holdCopyAdmission();
        jobs.lockParentOfJob(jobId);
        ReviewJob job = jobs.lockById(jobId).orElse(null);
        if (job == null || !holds(job, fence)) return Optional.empty();
        if (!job.isLegacyProducer())
            throw new IllegalStateException("A review whose producer is not LEGACY never composes");
        if (runs.end(fence, AgentRunStopReason.HANDED_OFF) != AgentRuns.EndOutcome.ENDED) return Optional.empty();
        AgentRunRef ended = new AgentRunRef(fence.runId(), fence.workspaceId());
        AgentRunRef composing = runs.continueAs(
                ended, fence.epoch(), AgentRunKind.REVIEW_COMPOSE, null, ReviewCompositionBasis.RETENTION);
        if (jobs.handOffToRun(jobId, fence.runId(), attempt(fence.epoch()), composing.id()) == 0)
            throw new IllegalStateException("The attempt's job moved under its lock, or it already handed off");
        reviewStart.requeue(job.getWorkspaceId(), job.getReviewId());
        return Optional.of(composing);
    }

    /**
     * Hands a passing composition failure to a fresh run, with a fresh work deadline. A charged hand-on spends one
     * retry and waits its usual backoff; a free one, for a provider outage ({@link ProviderOutages#handOnComposition}),
     * spends none and waits {@code delay}.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean retryComposition(
            UUID jobId, AgentRunFence fence, AgentRuns.Charge charge, @Nullable Duration delay) {
        receipts.holdCopyAdmission();
        jobs.lockParentOfJob(jobId);
        var job = jobs.lockById(jobId).orElse(null);
        if (job == null || !holds(job, fence) || !ResultAdmissionService.isAdmitted(job)) return false;
        if (runs.end(fence, AgentRunStopReason.FAILED) != AgentRuns.EndOutcome.ENDED) return false;
        var ended = fence.run();
        var wait =
                charge == AgentRuns.Charge.SPEND || delay == null ? AgentRuns.backoff(job.spentAttempts() + 1) : delay;
        var next = runs.continueAfter(ended, fence.epoch(), charge, wait, null, ReviewCompositionBasis.RETENTION);
        if (jobs.queueOnNextRun(jobId, fence.runId(), job.getAttempt(), next.id()) == 0)
            throw new IllegalStateException("The attempt's job moved under its lock");
        reviewStart.requeue(job.getWorkspaceId(), job.getReviewId());
        runs.retire(ended);
        return true;
    }

    /**
     * Ends an admitted review whose composition a provider outage stopped and whose deadline leaves no time for another
     * attempt. Its results stay, and settlement closes the review as provider-unavailable.
     *
     * @return whether the attempt still held its job
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean endProviderUnavailable(UUID jobId, AgentRunFence fence) {
        receipts.holdCopyAdmission();
        jobs.lockParentOfJob(jobId);
        var job = jobs.lockById(jobId).orElse(null);
        if (job == null || !holds(job, fence) || !ResultAdmissionService.isAdmitted(job)) return false;
        var output = mapper.createObjectNode().put("outcome", RefusalOutcome.PROVIDER_UNAVAILABLE.name());
        if (jobs.failCompositionUnconfirmed(jobId, fence.runId(), job.getAttempt(), Instant.now(), output) == 0)
            return false;
        repairs.stop(job.getWorkspaceId(), job.getReviewId(), CompositionStop.PROVIDER.name());
        ReviewJobTerminal.endRun(runs, fence, ReviewJobStatus.FAILED);
        events.publishEvent(new CompositionAttemptEnded(job.getWorkspaceId(), jobId));
        log.warn("The model provider stayed unavailable past the review's outage window: jobId={}", jobId);
        return true;
    }

    /** Continues an expired composition, with its domain relink in the reaper's transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    public LossOutcome continueExpiredComposition(AgentRunFence fence) {
        var job = jobs.lockByRun(fence.runId(), fence.workspaceId()).orElse(null);
        // A stale reaper may find no domain after the winner relinked it. Let the run CAS decide that race first.
        var delay = job == null ? Duration.ZERO : AgentRuns.backoff(job.spentAttempts() + 1);
        var next = runs.continueExpired(fence, delay, null, ReviewCompositionBasis.RETENTION);
        if (job == null || !holds(job, fence))
            throw new IllegalStateException("The expired composition's domain does not hold its run");
        if (jobs.queueOnNextRun(job.getId(), fence.runId(), job.getAttempt(), next.id()) == 0)
            throw new IllegalStateException("The attempt's job moved under its lock");
        reviewStart.requeue(job.getWorkspaceId(), job.getReviewId());
        runs.retire(fence.run());
        return new Continued(next);
    }

    /**
     * Continues a composition whose run passed its deadline on a fresh run, with the reaper's take-back in this
     * transaction. The attempt is spent, as a hand-on for a passing cause spends it: what earlier attempts prepared and
     * decided stays with the review, so the next attempt composes only what is still open, and an attempt past the retry
     * limit withholds it. A run that no admitted job still holds is not continued.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public LossOutcome continueOverdueComposition(AgentRunFence fence) {
        var job = jobs.lockByRun(fence.runId(), fence.workspaceId()).orElse(null);
        if (job == null || !holds(job, fence) || !ResultAdmissionService.isAdmitted(job)) return new End();
        var next = runs.continueOverdue(
                fence, AgentRuns.backoff(job.spentAttempts() + 1), null, ReviewCompositionBasis.RETENTION);
        if (jobs.queueOnNextRun(job.getId(), fence.runId(), job.getAttempt(), next.id()) == 0)
            throw new IllegalStateException("The attempt's job moved under its lock");
        reviewStart.requeue(job.getWorkspaceId(), job.getReviewId());
        runs.retire(fence.run());
        // Apart from the hand-on of a loop that stopped for its deadline and closed in time: this run overran its
        // close.
        var handedOn = meters.counter(
                AgentMetrics.AGENT_JOB_COMPOSITION_STOPPED, "cause", "deadline", "outcome", "overrun_continued");
        UUID reviewId = job.getReviewId();
        UUID jobId = job.getId();
        TransactionCallbacks.afterCommit(() -> {
            handedOn.increment();
            log.atWarn()
                    .addKeyValue("event.name", "practice_review.composition.deadline_passed")
                    .addKeyValue(StructuredLogKeys.REVIEW_ID, reviewId)
                    .addKeyValue(StructuredLogKeys.JOB_ID, jobId)
                    .addKeyValue(StructuredLogKeys.RUN_ID, fence.runId())
                    .addKeyValue("run.next_id", next.id())
                    .log("A review's composition passed its deadline before it closed; another attempt continues it");
        });
        return new Continued(next);
    }

    private Counter compositionUnconfirmed(AgentRunStopReason reason) {
        return Counter.builder(AgentMetrics.AGENT_JOB_COMPOSITION_STOPPED)
                .description("Admitted reviews whose runs ended before they confirmed each destination")
                .tag("cause", reason == AgentRunStopReason.DEADLINE ? "deadline" : "retries_exhausted")
                .tag("outcome", "unrecorded")
                .register(meters);
    }

    /** The work deadline shared by the model, composer and provider readback, before the driver's abort. */
    public static Instant compositionWorkDeadline(Instant runDeadline) {
        return runDeadline.minus(COMPOSITION_CLOSE_WINDOW);
    }

    /**
     * Starts a composition's window at its first claim, so the time that its run waited in the queue does not count
     * against its work. A later claim of the same run keeps the window: a deadline never moves later. A composition run
     * is queued without a deadline for this reason. The run leaves time after its work to record its stop and close
     * the attempt.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void startCompositionWindow(AgentRunLease lease) {
        runs.limit(
                lease.fence(),
                lease.leasedAt().plus(properties.compositionTimeout()).plus(COMPOSITION_CLOSE_WINDOW));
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
     * Whether a queued job spent every attempt its retry limit gives it: one more for a review with staged results,
     * which seals and withholds them, and {@link #WITHHOLD_ATTEMPTS} more for an admitted review, which withholds what
     * it has open.
     */
    boolean retriesExhausted(ReviewJob job, boolean staged) {
        int limit = capacity.reviewRetries();
        return ResultAdmissionService.isAdmitted(job)
                ? job.spentAttempts() >= limit + WITHHOLD_ATTEMPTS
                : job.spentAttempts() > limit + (staged ? 1 : 0);
    }
}
