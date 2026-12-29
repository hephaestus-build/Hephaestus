package de.tum.cit.aet.hephaestus.reviews.job;

import de.tum.cit.aet.hephaestus.agentruns.catalog.LlmModelUnavailableException;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunHold;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunLease;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunRef;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunStopReason;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.model.FrozenRunModel;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelAdmission;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelBudgets;
import de.tum.cit.aet.hephaestus.agentruns.usage.LlmBudgetBlockReason;
import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.reviews.composer.CompositionStop;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.handler.spi.JobPreparationException;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewPermission.Later;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewPermission.May;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewPermission.Never;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewPermission.Why;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStart;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer;
import de.tum.cit.aet.hephaestus.workspaces.spi.SharedWorkAiPermission;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

@Component
@ConditionalOnAgentRuntime
@ConditionalOnBooleanProperty(RuntimeRole.AGENT_ENABLED_PROPERTY)
@WorkspaceAgnostic("The claim leases the next review run of every workspace; the run carries its workspace")
@NamedInterface(name = "jobs", propagate = false)
public class ReviewJobClaimService {
    private static final Logger log = LoggerFactory.getLogger(ReviewJobClaimService.class);
    private static final Duration BUDGET_HOLD_INTERVAL = Duration.ofHours(1);

    /** How long a review that its pool refused waits before a dispatch may start a sandbox for it again. */
    private static final Duration BUDGET_HOLD_MAX_JOB_AGE = Duration.ofDays(7);

    /** Delay before a claim checks an unreadable board review switch again. Each wait spends a retry. */
    private static final Duration BOARD_CHECK_RETRY_INTERVAL = Duration.ofMinutes(1);

    private final ReviewJobRepository jobRepository;
    private final ReviewMemberAiPolicy memberAiPolicy;
    private final ReviewPermission permission;
    private final ReviewMethodVerifier methods;
    private final ReviewJobAssignments assignments;
    private final ReviewStart reviewStart;
    private final RunModelBudgets budgets;
    private final RunModelAdmission models;
    private final ReviewJobTelemetry jobTelemetry;
    private final ReviewPoolAdmission poolAdmission;
    private final AgentRuns runs;
    private final ReviewRunKind reviewRuns;

    public ReviewJobClaimService(
            ReviewJobRepository jobRepository,
            ReviewMemberAiPolicy memberAiPolicy,
            ReviewPermission permission,
            ReviewMethodVerifier methods,
            ReviewJobAssignments assignments,
            ReviewStart reviewStart,
            RunModelBudgets budgets,
            RunModelAdmission models,
            ReviewJobTelemetry jobTelemetry,
            ReviewPoolAdmission poolAdmission,
            AgentRuns runs,
            ReviewRunKind reviewRuns) {
        this.jobRepository = jobRepository;
        this.runs = runs;
        this.reviewRuns = reviewRuns;
        this.poolAdmission = poolAdmission;
        this.memberAiPolicy = memberAiPolicy;
        this.permission = permission;
        this.methods = methods;
        this.assignments = assignments;
        this.reviewStart = reviewStart;
        this.budgets = budgets;
        this.models = models;
        this.jobTelemetry = jobTelemetry;
    }

    /** Records the pool that the job's measurement now counts in, and how long it waited for its first admission. */
    private void admitToPool(ReviewJob job, long poolId) {
        job.setCallPoolId(poolId);
        if (job.getAdmittedAt() != null) return;
        Instant admitted = Instant.now();
        job.setAdmittedAt(admitted);
        String pool = poolAdmission.poolLabel(poolId);
        Duration waited = Duration.between(job.getSubmittedAt(), admitted);
        TransactionCallbacks.afterCommit(() -> jobTelemetry.poolAdmitted(pool, waited));
    }

    sealed interface ClaimAttempt {}

    /** The run's model pool takes no other measuring review now, so the run waits for its next pull. */
    record PoolWait(UUID runId, long poolId) implements ClaimAttempt {}

    /** The trial must wait. Its hold gives the sandbox back, so it keeps no place in its model pool meanwhile. */
    record TrialWait(AgentRunHold reason) implements ClaimAttempt {}

    /** The workspace or a person of the review ended it for good. The cause is what every reader may learn, or null. */
    record NotServed(ServingAnswer.@Nullable EndReason cause) implements ClaimAttempt {}

    enum ClaimOutcome implements ClaimAttempt {
        /** The workspace's budget holds the job. */
        BUDGET_HELD,
        /** The tool refuses this server's access to the work for now; the wait spends no retry. */
        SOURCE_HELD,
        /** The provider paused this server's access to the tool of the work; the wait spends no retry. */
        SOURCE_PAUSED,
        /** Something keeps the review from its start only for now; the wait spends no retry. */
        WAITS,
        /** The board review switch could not be read; the run waits and spends a retry, so the wait has an end. */
        BOARD_CHECK_FAILED
    }

    /**
     * A claimed attempt.
     *
     * @param withholdOnly the reason to withhold open results of an admitted review during composition.
     *     The attempt makes no model call.
     */
    @NamedInterface(name = "jobs", propagate = false)
    public record ClaimResult(
            ReviewJob job,
            AgentRunFence fence,
            @Nullable FrozenRunModel model,
            String itemKind,
            @Nullable CompositionStop withholdOnly)
            implements ClaimAttempt {
        ClaimResult(ReviewJob job, AgentRunFence fence, @Nullable FrozenRunModel model, String itemKind) {
            this(job, fence, model, itemKind, null);
        }
    }

    record TerminalClaim(ReviewJob job, ReviewJobStatus status) implements ClaimAttempt {}

    /** {@link ReviewRunKind#startCompositionWindow}, in the transaction that claimed the composition. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void startCompositionWindow(AgentRunLease lease) {
        reviewRuns.startCompositionWindow(lease);
    }

    /**
     * Starts the job that the sandbox leased under {@code fence}, in the caller's transaction.
     * The claim uses the server's checks except for room and quota, because the sandbox already exists.
     * A claim that cannot start leaves no lease. A refused job ends with its run.
     * A waiting job returns to the queue with its run without spending an attempt.
     *
     * @return the started attempt, or empty if the run ended or returned to the queue
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<ClaimResult> claimLeased(AgentRunFence fence) {
        Optional<ReviewJob> locked =
                jobRepository.lockParentForQueuedClaim(fence.runId()).isEmpty()
                        ? Optional.empty()
                        : jobRepository.lockQueuedByRun(fence);
        if (locked.isEmpty()) {
            // A lifecycle write holds the review or its job; the run waits for a later pull.
            runs.defer(fence, AgentRuns.Deferral.LOCKED);
            return Optional.empty();
        }
        ReviewJob job = locked.get();
        if (reviewRuns.rejectOtherEngine(job, fence)) return Optional.empty();
        var logScope = new ReviewJobLogScope(job, fence);
        try {
            ClaimAttempt claimed;
            try {
                claimed = claimLocked(job, fence);
            } catch (JobPreparationException failure) {
                failPreparation(job, fence, failure);
                return Optional.empty();
            }
            return switch (claimed) {
                case ClaimResult started -> Optional.of(started);
                case TerminalClaim ended -> {
                    ReviewJobTerminal.endRun(runs, fence, ended.status());
                    yield Optional.empty();
                }
                case NotServed(var cause) -> {
                    // What a boundary records for a review that already runs.
                    reviewRuns.refused(fence.run(), fence.epoch(), cause);
                    runs.end(fence, AgentRunStopReason.AUTHORITY_CHANGED);
                    jobTelemetry.claimRefused("not_served");
                    yield Optional.empty();
                }
                case PoolWait waiting -> {
                    runs.deferReviewForPool(fence);
                    yield Optional.empty();
                }
                case TrialWait(var reason) -> {
                    runs.requeue(fence, AgentRuns.Charge.FREE, ReviewSourceHold.TRIAL_INTERVAL, reason);
                    yield Optional.empty();
                }
                case ClaimOutcome held -> {
                    switch (held) {
                        case WAITS -> runs.defer(fence, AgentRuns.Deferral.LOCKED);
                        case BOARD_CHECK_FAILED ->
                            runs.requeue(fence, AgentRuns.Charge.SPEND, BOARD_CHECK_RETRY_INTERVAL, null);
                        case SOURCE_HELD -> {
                            jobRepository.deleteCapturedWork(job.getWorkspaceId(), job.getId());
                            jobRepository.clearStepsWithoutResult(job.getWorkspaceId(), job.getId());
                            runs.requeue(fence, AgentRuns.Charge.FREE, ReviewSourceHold.INTERVAL, AgentRunHold.SOURCE);
                        }
                        case SOURCE_PAUSED ->
                            runs.requeue(
                                    fence,
                                    AgentRuns.Charge.FREE,
                                    ReviewSourceHold.INTERVAL,
                                    AgentRunHold.SOURCE_PAUSED);
                        case BUDGET_HELD ->
                            runs.requeue(fence, AgentRuns.Charge.FREE, BUDGET_HOLD_INTERVAL, AgentRunHold.BUDGET);
                    }
                    yield Optional.empty();
                }
            };
        } finally {
            logScope.close();
        }
    }

    /** Fails a job whose inputs could not be prepared, and ends its run, in the caller's transaction. */
    private TerminalClaim failPreparation(ReviewJob job, AgentRunFence fence, JobPreparationException failure) {
        PreparationFailure preparation = PreparationFailure.of(PreparationFailure.Stage.INPUTS, failure);
        job.fail(Instant.now());
        job.setErrorMessage(preparation.message());
        jobRepository.save(job);
        ReviewJobTerminal.endRun(runs, fence, ReviewJobStatus.FAILED);
        jobRepository.recordPreparationFailure(
                job.getId(),
                job.getWorkspaceId(),
                job.getAttempt(),
                job.getRunId(),
                preparation.diagnosis(job.getAttempt()));
        jobTelemetry.preparationFailed(job, preparation, "FAILED");
        return new TerminalClaim(job, ReviewJobStatus.FAILED);
    }

    private ClaimAttempt claimLocked(ReviewJob job, AgentRunFence fence) {
        int maxRetries = runs.capacity().reviewRetries();

        if (memberAiPolicy.isJobSuppressed(job)) return cancelErased(job);
        // The claim holds the review and job. Reuse its frozen assignments, but read every policy live.
        var assigned = assignments.load(job);
        ReviewPermission.Decision may = mayStart(job);
        Why why = may instanceof Never never ? never.why() : null;
        if (why == Why.UNATTRIBUTED) return cancelUnattributed(job);
        if (why == Why.ERASED) return cancelErased(job);
        if (why == Why.REQUESTER_LEFT) return cancelLeft(job);

        // A trial or a review handed to another producer has no composition to resume after a lost lease.
        if (ResultAdmissionService.isAdmitted(job) && !reviewRuns.composes(job)) {
            job.completeHandedOff(Instant.now());
            jobRepository.save(job);
            return new TerminalClaim(job, ReviewJobStatus.COMPLETED);
        }

        // Queued again after its results were admitted: a new attempt would capture the work
        // anew, and its citations would not be the ones the admission verified. Its earlier attempt
        // was billed when it was requeued, and nothing has run since. Only an attempt handed on to
        // compose is claimed. A check below that would refuse it instead claims it to withhold what
        // is still open with that cause, because a refused review would leave its destinations
        // without a reason. An erasure above cancels it: an erased person gets no new rows.
        boolean composing = ResultAdmissionService.isContinuation(job);
        if (ResultAdmissionService.isAdmitted(job) && !composing) {
            job.fail(Instant.now());
            job.setErrorMessage(ResultAdmissionService.INTERRUPTED_AFTER_ADMISSION);
            jobRepository.save(job);
            return new TerminalClaim(job, ReviewJobStatus.FAILED);
        }

        // The board review switch comes before every other refusal but erasure: no member's choice, budget or model may
        // answer for a review that no model may read. A refused job is cancelled, also with saved results, because an
        // attempt that
        // only withholds still prepares its sandbox for an open practice. Only a composition, which reads no work, is
        // claimed to withhold.
        if (may == null) {
            if (!retriesExhausted(job, assignments.hasSavedResults(job))) return ClaimOutcome.BOARD_CHECK_FAILED;
            job.fail(Instant.now());
            job.setErrorMessage(
                    RunnerEnd.retriesExhausted(job, runs.requireFacts(job.run()).spentAttempts()));
            jobRepository.save(job);
            return new TerminalClaim(job, ReviewJobStatus.FAILED);
        }
        if (why == Why.BOARD_REVIEWS_OFF) {
            if (composing) return claimToWithhold(job, fence, assigned, CompositionStop.BOARD_REVIEWS_OFF);
            job.cancel(
                    ReviewJobCancellationReason.BOARD_REVIEWS_OFF, SharedWorkAiPermission.NOT_PERMITTED, Instant.now());
            jobRepository.save(job);
            jobTelemetry.claimRefused("board_reviews_off");
            return new TerminalClaim(job, ReviewJobStatus.CANCELLED);
        }

        // One gate and one metric for each choice that keeps the models from the work. What staff see of the job
        // must not tell In-house from No AI, because the choice is private (ADR 0125 decision 1).
        if (why == Why.AI_CHOICE || memberAiPolicy.choiceExcludesEveryReadyModel(job, assigned)) {
            if (composing) return claimToWithhold(job, fence, assigned, CompositionStop.NO_AI);
            return refuseMemberAi(job);
        }

        if (may instanceof Later) {
            if (ReviewSourceHold.casePaused(job, assignments)) return new TrialWait(AgentRunHold.SOURCE_PAUSED);
            var hold = sourceHold(job);
            return hold == null ? ClaimOutcome.WAITS : hold;
        }
        if (may instanceof Never never && why != Why.HIDDEN) return new NotServed(never.cause());

        // Before retries, budget, model and pool: a review that a newer update replaced, or that is provably obsolete,
        // ends here, so its claim spends no sandbox, capture or model call. It holds no row of a person or of the
        // workspace yet, because the end of a review waits for the write fence of each person.
        ReviewStopReason ended = reviewStart.endIfUnwanted(job.getWorkspaceId(), job.getReviewId());
        if (ended != null) {
            var reason = ReviewJobCancellationReason.forEndedReview(ended);
            return cancelEnded(job, reason, "Its review ended before it started: " + ended.name() + ".");
        }
        if (why == Why.HIDDEN) {
            if (!reviewStart.endForHiddenPeople(job.getWorkspaceId(), job.getReviewId())) return cancelWithParent(job);
            return cancelEnded(
                    job, ReviewJobCancellationReason.REVIEW_ENDED, "Nobody whose work it reads is reviewed any more.");
        }

        // Before retries, budget and model: an attempt could read no source, and a composition would withhold its
        // feedback for a refusal that passes.
        var hold = sourceHold(job);
        if (hold != null) return hold;

        boolean retained = assignments.hasSavedResults(job);
        // Past the retry limit, the run still offers a lost attempt a few times, so that a review with saved results
        // can withhold what it has open. Anything else past the limit ends here.
        if (retriesExhausted(job, retained)) {
            job.fail(Instant.now());
            if (ResultAdmissionService.isAdmitted(job)) {
                // Its results stay. Settlement closes the review as partial: nothing confirms each destination.
                job.dropReport(RefusalOutcome.COMPOSITION_UNCONFIRMED);
                TransactionCallbacks.afterCommit(() -> jobTelemetry.compositionUnconfirmed(job, fence));
            } else {
                stopMeasurement(job, ReviewStopReason.TIMED_OUT);
                job.setErrorMessage(RunnerEnd.retriesExhausted(
                        job, runs.requireFacts(job.run()).spentAttempts()));
            }
            jobRepository.save(job);
            return new TerminalClaim(job, ReviewJobStatus.FAILED);
        }
        // A restart between the seal and hand-off also comes here. The next claim must never pick up a
        // model assigned since submission, even when the workspace now has one.
        if (composing
                && ReviewJob.withoutModel(job.getConfigSnapshot())
                && ReviewJob.feedbackConfig(job.getConfigSnapshot()) == null)
            return claimToWithhold(job, fence, assigned, CompositionStop.NO_MODEL);

        // Past the retry limit, a composition and a review with saved results withhold what is open, without a model.
        int spent = composing
                ? spentOnComposition(job)
                : runs.requireFacts(job.run()).spentAttempts();
        if (spent > maxRetries && (composing || retained))
            return claimToWithhold(job, fence, assigned, CompositionStop.RETRIES_EXHAUSTED);

        boolean programsOnly = !composing && ReviewJob.withoutModel(job.getConfigSnapshot());
        if (programsOnly && !ReviewMethodVerifier.programsOnly(assigned)) return refuseUnavailableModel(job);
        ModelRoute budgetRoute =
                programsOnly ? null : memberAiPolicy.route(job, assigned).orElse(null);
        LlmBudgetBlockReason blockReason =
                programsOnly ? LlmBudgetBlockReason.NONE : budgets.verdict(job.getWorkspaceId(), budgetRoute);
        if (blockReason != LlmBudgetBlockReason.NONE) {
            if (composing || assignments.readyToSeal(job, assigned))
                return claimToWithhold(job, fence, assigned, CompositionStop.BUDGET);
            var since = Objects.requireNonNullElse(job.getAdmittedAt(), job.getSubmittedAt());
            if (blockReason != LlmBudgetBlockReason.NOT_CHOSEN
                    && !Instant.now().isBefore(since.plus(runs.capacity().modelOutageWindow()))) {
                if (retained) return claimToWithhold(job, fence, assigned, CompositionStop.DEADLINE);
                job.fail(Instant.now());
                stopMeasurement(job, ReviewStopReason.TIMED_OUT);
                job.setErrorMessage("The review's waiting window ended.");
                jobRepository.save(job);
                return new TerminalClaim(job, ReviewJobStatus.FAILED);
            }
            return holdOrCancelOverBudget(job, blockReason, budgetRoute);
        }

        // A source can become restricted during the budget check. Recheck it against the same assignments.
        // Before the job starts, refresh availability and grants. Refuse a changed binding so the queued job keeps the
        // model, behavior and price it froze at submission.
        ModelRoute route =
                programsOnly ? null : memberAiPolicy.route(job, assigned).orElse(null);
        FrozenRunModel model = route == null ? null : admitModels(job, route, assigned);
        if (!programsOnly && model == null)
            return composing || retained
                    ? claimToWithhold(job, fence, assigned, CompositionStop.MODEL_UNAVAILABLE)
                    : refuseUnavailableModel(job);
        String itemKind = assigned.getFirst().item().kind().value();
        JsonNode config = model == null ? job.getConfigSnapshot() : model.json();
        ReviewPoolAdmission.Claim pool = null;
        // An attempt without an open practice only seals, so it waits for no place in the pool.
        if (model != null && !composing && !assignments.nothingOpen(job, assigned)) {
            // The dispatch already held this review until its pool had room (ReviewPoolAdmission); the pool's lock
            // makes the check exact when two servers dispatched reviews of one pool at once.
            pool = poolAdmission.claim(model.target(), job, fence);
            if (!pool.admitted()) return new PoolWait(fence.runId(), pool.poolId());
        }

        // Asked again, and held until the start commits. Whatever changed since the first answer, the run goes back
        // without a spent retry, and its next claim finds and records the reason.
        if (!(permission.askHeld(job.run()) instanceof May)) return ClaimOutcome.WAITS;
        // Two servers can dispatch trials of one workspace at once. Only here is their number exact.
        if (assignments.trialWaits(job)) return new TrialWait(AgentRunHold.MODEL_POOL);

        if (!reviewStart.start(job.getWorkspaceId(), job.getReviewId())) return cancelWithParent(job);
        if (pool != null) {
            admitToPool(job, pool.poolId());
            config = models.withSessionLimit(config, pool.sessionLimit());
        } else if (!composing) {
            // An earlier attempt can have held a place. Preparation measures nothing without a reserved session, also
            // if a practice opens after this claim.
            job.setCallPoolId(null);
            if (!programsOnly) config = models.withSessionLimit(config, 0);
        }
        if (!composing) {
            var frozen = (ObjectNode) config.deepCopy();
            var planningBudget = job.getConfigSnapshot().get(ReviewJob.PLANNING_BUDGET);
            if (planningBudget != null) frozen.set(ReviewJob.PLANNING_BUDGET, planningBudget);
            else if (model != null) {
                var tokens = budgets.planningTokens(job.getWorkspaceId(), model.json());
                if (tokens == null) frozen.putNull(ReviewJob.PLANNING_BUDGET);
                else frozen.put(ReviewJob.PLANNING_BUDGET, tokens.longValue());
            } else frozen.putNull(ReviewJob.PLANNING_BUDGET);
            config = frozen;
        }
        job.start(Instant.now());
        job.setConfigSnapshot(config);
        jobRepository.save(job);

        return new ClaimResult(job, fence, model, itemKind);
    }

    private @Nullable ClaimOutcome sourceHold(ReviewJob job) {
        var reason = ReviewSourceHold.reason(job, reviewStart, assignments);
        if (reason == null) return null;
        return reason == AgentRunHold.SOURCE_PAUSED ? ClaimOutcome.SOURCE_PAUSED : ClaimOutcome.SOURCE_HELD;
    }

    /** Whether the review may start, without a lock; null when the board review switch could not be read. */
    private ReviewPermission.@Nullable Decision mayStart(ReviewJob job) {
        try {
            return permission.askBeforeClaim(job.run());
        } catch (ReviewMemberAiPolicy.BoardSwitchUnreadable failure) {
            log.warn(
                    "The board review switch could not be read; the claim waits: jobId={}, failure={}",
                    job.getId(),
                    failure.getClass().getSimpleName());
            return null;
        }
    }

    private TerminalClaim cancelEnded(ReviewJob job, ReviewJobCancellationReason reason, String message) {
        job.cancel(reason, message, Instant.now());
        jobRepository.save(job);
        jobTelemetry.claimRefused(reason.name().toLowerCase(Locale.ROOT));
        return new TerminalClaim(job, ReviewJobStatus.CANCELLED);
    }

    /**
     * The review was cancelled or has ended, and its cancellation has not reached this job, for example after a
     * restart. Left queued, the job would come first in every poll and never run.
     */
    private TerminalClaim cancelWithParent(ReviewJob job) {
        // The parent's lock is held, so a cancellation listener that has not reached this job cannot change the stop.
        var reason = ReviewJobCancellationReason.forEndedReview(
                reviewStart.stopReason(job.getWorkspaceId(), job.getReviewId()));
        job.cancel(reason, "Its review was cancelled or has ended.", Instant.now());
        jobRepository.save(job);
        return new TerminalClaim(job, ReviewJobStatus.CANCELLED);
    }

    /** Claims an attempt that makes no model call: it withholds what its review still has open, with this cause. */
    private ClaimAttempt claimToWithhold(
            ReviewJob job, AgentRunFence fence, List<ReviewAssignmentSnapshot> assigned, CompositionStop cause) {
        String itemKind = assigned.getFirst().item().kind().value();
        if (!reviewStart.start(job.getWorkspaceId(), job.getReviewId())) return cancelWithParent(job);
        job.start(Instant.now());
        // It holds no place in its pool. A review that still has an open practice prepares it, with a session for each.
        job.setCallPoolId(null);
        boolean programsOnly = ReviewJob.withoutModel(job.getConfigSnapshot());
        if (!programsOnly && !ResultAdmissionService.isContinuation(job))
            job.setConfigSnapshot(models.withSessionLimit(
                    job.getConfigSnapshot(), assignments.nothingOpen(job, assigned) ? 0 : assigned.size()));
        if (!ResultAdmissionService.isAdmitted(job))
            stopMeasurement(
                    job,
                    switch (cause) {
                        case BUDGET, DEADLINE, RETRIES_EXHAUSTED -> ReviewStopReason.TIMED_OUT;
                        case MODEL_UNAVAILABLE, NO_MODEL -> ReviewStopReason.MODEL_UNAVAILABLE;
                        default -> ReviewStopReason.EXECUTION_FAILED;
                    });
        jobRepository.save(job);
        return new ClaimResult(job, fence, programsOnly ? null : models.read(job.getConfigSnapshot()), itemKind, cause);
    }

    private static void stopMeasurement(ReviewJob job, ReviewStopReason reason) {
        var config = (ObjectNode) job.getConfigSnapshot().deepCopy();
        job.setConfigSnapshot(config.put(ReviewJob.MEASUREMENT_STOP, reason.name()));
    }

    // Readmission refuses a changed tier slot, an unavailable model and one that no longer resolves to the frozen model
    // alike: each leaves the job's model unavailable.
    private @Nullable FrozenRunModel admitModels(
            ReviewJob job, ModelRoute route, List<ReviewAssignmentSnapshot> assigned) {
        try {
            var frozen = ReviewJob.feedbackConfig(job.getConfigSnapshot());
            if (frozen == null) return null;
            var admitted = models.readmit(route, frozen).orElse(null);
            if (admitted == null) return null;
            methods.requireReviewModel(assigned, route);
            return admitted;
        } catch (LlmModelUnavailableException | ReviewJobStateConflictException failure) {
            return null;
        }
    }

    // Queued work can outpace budget updates, so claim must recheck the cap.
    // Hold without consuming an attempt; a month rollover, a raised cap or a chosen budget can release it.
    private ClaimAttempt holdOrCancelOverBudget(
            ReviewJob job, LlmBudgetBlockReason blockReason, @Nullable ModelRoute route) {
        Instant now = Instant.now();
        boolean tooOldToHold = job.getSubmittedAt() != null
                && Duration.between(job.getSubmittedAt(), now).compareTo(BUDGET_HOLD_MAX_JOB_AGE) > 0;
        if (tooOldToHold) {
            job.cancel(ReviewJobCancellationReason.BUDGET_EXHAUSTED, cancelledOverBudget(blockReason, route), now);
            jobRepository.save(job);
            log.info(
                    "Cancelling claim — job older than {} days: jobId={}, workspaceId={}, blockReason={}",
                    BUDGET_HOLD_MAX_JOB_AGE.toDays(),
                    job.getId(),
                    job.getWorkspaceId(),
                    blockReason);
            jobTelemetry.claimRefused("budget_exhausted");
            jobTelemetry.budgetRefused();
            return new TerminalClaim(job, ReviewJobStatus.CANCELLED);
        }
        log.info(
                "Holding claim — {} jobId={}, workspaceId={}, retryIn={}",
                heldBecause(blockReason, route),
                job.getId(),
                job.getWorkspaceId(),
                BUDGET_HOLD_INTERVAL);
        jobTelemetry.budgetHeld();
        return ClaimOutcome.BUDGET_HELD;
    }

    /** A budget that nobody chose names who chooses it: an instance admin for shared models, else a workspace admin. */
    private static String cancelledOverBudget(LlmBudgetBlockReason blockReason, @Nullable ModelRoute route) {
        String age = BUDGET_HOLD_MAX_JOB_AGE.toDays() + " days old.";
        if (blockReason == LlmBudgetBlockReason.NOT_CHOSEN)
            return "Cancelled. This job is more than " + age + " " + heldBecause(blockReason, route);
        return "Cancelled. The monthly AI budget is exceeded, and this job is more than " + age;
    }

    private static String heldBecause(LlmBudgetBlockReason blockReason, @Nullable ModelRoute route) {
        return switch (blockReason) {
            case EXHAUSTED -> "monthly LLM budget exhausted.";
            case NOT_CHOSEN ->
                route == null
                        ? "monthly LLM budget not chosen."
                        : route.funding().budgetNotChosenMessage();
            case NONE, UNPRICED_USAGE_BLOCKED -> "monthly LLM budget unverifiable (cap set).";
        };
    }

    /** Cancels a job that the AI choice of a person of the review does not allow. */
    private TerminalClaim refuseMemberAi(ReviewJob job) {
        job.cancel(
                ReviewJobCancellationReason.MEMBER_AI_DECLINED,
                "The AI choice of a person of this review does not allow it.",
                Instant.now());
        jobRepository.save(job);
        jobTelemetry.claimRefused("member_ai_declined");
        return new TerminalClaim(job, ReviewJobStatus.CANCELLED);
    }

    private ClaimAttempt refuseUnavailableModel(ReviewJob job) {
        String message = "The configured model is not available.";
        job.cancel(ReviewJobCancellationReason.MODEL_UNAVAILABLE, message, Instant.now());
        jobRepository.save(job);
        jobTelemetry.modelRefused();
        jobTelemetry.claimRefused("model_unavailable");
        log.info("Refusing claim — configured model unavailable: jobId={}", job.getId());
        return new TerminalClaim(job, ReviewJobStatus.CANCELLED);
    }

    private TerminalClaim cancelErased(ReviewJob job) {
        job.cancel(
                ReviewJobCancellationReason.PERSON_DATA_ERASED,
                "A personal-data erasure request blocks this job.",
                Instant.now());
        jobRepository.save(job);
        jobTelemetry.claimRefused("person_data_erased");
        return new TerminalClaim(job, ReviewJobStatus.CANCELLED);
    }

    /**
     * The AI choice of the member who asked decides the model of a board review, and a former member has none here.
     */
    private TerminalClaim cancelLeft(ReviewJob job) {
        job.cancel(
                ReviewJobCancellationReason.REVIEW_ENDED,
                "The member who asked for this board review is no longer a member.",
                Instant.now());
        jobRepository.save(job);
        jobTelemetry.claimRefused("requester_left");
        return new TerminalClaim(job, ReviewJobStatus.CANCELLED);
    }

    /** Nothing was erased: the release cannot tell whom a source of the job names, so no model may read it. */
    private TerminalClaim cancelUnattributed(ReviewJob job) {
        job.cancel(
                ReviewJobCancellationReason.PERSON_ATTRIBUTION_UNKNOWN,
                "No owner can tell whose data a source of this job holds.",
                Instant.now());
        jobRepository.save(job);
        jobTelemetry.claimRefused("person_attribution_unknown");
        return new TerminalClaim(job, ReviewJobStatus.CANCELLED);
    }

    /**
     * Whether a queued job spent every attempt its retry limit gives it. A review with saved results can still seal
     * them. An admitted review gets {@link ReviewRunKind#WITHHOLD_ATTEMPTS} more to withhold what it has open.
     */
    private boolean retriesExhausted(ReviewJob job, boolean saved) {
        int limit = runs.capacity().reviewRetries();
        int spent = runs.requireFacts(job.run()).spentAttempts();
        return ResultAdmissionService.isAdmitted(job)
                ? spentOnComposition(job) >= limit + ReviewRunKind.WITHHOLD_ATTEMPTS
                : !saved && spent > limit;
    }

    /** Measurement retries do not spend a composition's chance to deliver admitted results. */
    private int spentOnComposition(ReviewJob job) {
        int spent = runs.requireFacts(job.run()).spentAttempts();
        var measurement = job.getHandedOffRunId();
        if (measurement == null) return spent;
        return runs.facts(new AgentRunRef(measurement, job.getWorkspaceId()))
                .map(before -> Math.max(0, spent - before.spentAttempts()))
                .orElse(spent);
    }
}
