package de.tum.cit.aet.hephaestus.agent.job;

import de.tum.cit.aet.hephaestus.agent.catalog.LlmModelUnavailableException;
import de.tum.cit.aet.hephaestus.agent.composer.CompositionStop;
import de.tum.cit.aet.hephaestus.agent.config.ConfigSnapshot;
import de.tum.cit.aet.hephaestus.agent.config.WorkspaceModelAssignment;
import de.tum.cit.aet.hephaestus.agent.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.agent.handler.spi.JobPreparationException;
import de.tum.cit.aet.hephaestus.agent.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agent.run.AgentRunHold;
import de.tum.cit.aet.hephaestus.agent.run.AgentRunLease;
import de.tum.cit.aet.hephaestus.agent.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agent.usage.LlmAdmissionService;
import de.tum.cit.aet.hephaestus.agent.usage.LlmBudgetBlockReason;
import de.tum.cit.aet.hephaestus.agent.usage.LlmBudgetService;
import de.tum.cit.aet.hephaestus.agent.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.core.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.core.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.core.runtime.RuntimeRole;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackProducer;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewStart;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.workspace.spi.DataHandlingTier;
import de.tum.cit.aet.hephaestus.workspace.spi.TeamAiPermission;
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
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@Component
@ConditionalOnAgentRuntime
@ConditionalOnBooleanProperty(RuntimeRole.AGENT_ENABLED_PROPERTY)
@WorkspaceAgnostic("The claim leases the next review run of every workspace; the run carries its workspace")
public class ReviewJobClaimService {
    private static final Logger log = LoggerFactory.getLogger(ReviewJobClaimService.class);
    private static final Duration BUDGET_HOLD_INTERVAL = Duration.ofHours(1);

    /** How long a review that its pool refused waits before a dispatch may start a sandbox for it again. */
    private static final Duration BUDGET_HOLD_MAX_JOB_AGE = Duration.ofDays(7);

    /** How long a job whose team AI rule could not be read waits before a claim asks again; each wait spends a retry. */
    private static final Duration TEAM_CHECK_RETRY_INTERVAL = Duration.ofMinutes(1);

    private final ReviewJobRepository jobRepository;
    private final ReviewMemberAiPolicy memberAiPolicy;
    private final ReviewMethodVerifier methods;
    private final ReviewJobAssignments assignments;
    private final ObjectMapper objectMapper;
    private final ReviewStart reviewStart;
    private final LlmBudgetService llmBudgetService;
    private final @Nullable LlmAdmissionService llmAdmissionService;
    private final ReviewJobTelemetry jobTelemetry;
    private final ReviewPoolAdmission poolAdmission;
    private final AgentRuns runs;
    private final ReviewRunKind reviewRuns;

    public ReviewJobClaimService(
            ReviewJobRepository jobRepository,
            ReviewMemberAiPolicy memberAiPolicy,
            ReviewMethodVerifier methods,
            ReviewJobAssignments assignments,
            ObjectMapper objectMapper,
            ReviewStart reviewStart,
            LlmBudgetService llmBudgetService,
            @Nullable LlmAdmissionService llmAdmissionService,
            ReviewJobTelemetry jobTelemetry,
            ReviewPoolAdmission poolAdmission,
            AgentRuns runs,
            ReviewRunKind reviewRuns) {
        this.jobRepository = jobRepository;
        this.runs = runs;
        this.reviewRuns = reviewRuns;
        this.poolAdmission = poolAdmission;
        this.memberAiPolicy = memberAiPolicy;
        this.methods = methods;
        this.assignments = assignments;
        this.objectMapper = objectMapper;
        this.reviewStart = reviewStart;
        this.llmBudgetService = llmBudgetService;
        this.llmAdmissionService = llmAdmissionService;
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

    enum ClaimOutcome implements ClaimAttempt {
        /** The workspace's budget holds the job. */
        BUDGET_HELD,
        /** The team AI rule could not be read; the run waits and spends a retry, so the wait has an end. */
        TEAM_CHECK_FAILED
    }

    /**
     * A claimed attempt.
     *
     * @param withholdOnly for an admitted review handed on to compose, the cause a claim check met: the attempt makes no
     *     model call and withholds what is still open with it
     */
    public record ClaimResult(
            ReviewJob job,
            AgentRunFence fence,
            ConfigSnapshot snapshot,
            String itemKind,
            @Nullable CompositionStop withholdOnly)
            implements ClaimAttempt {
        ClaimResult(ReviewJob job, AgentRunFence fence, ConfigSnapshot snapshot, String itemKind) {
            this(job, fence, snapshot, itemKind, null);
        }
    }

    record TerminalClaim(ReviewJob job, ReviewJobStatus status) implements ClaimAttempt {}

    /** {@link ReviewRunKind#startCompositionWindow}, in the transaction that claimed the composition. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void startCompositionWindow(AgentRunLease lease) {
        reviewRuns.startCompositionWindow(lease);
    }

    /**
     * Starts the job of the run that its sandbox just leased under {@code fence}, in the caller's transaction: the same checks as a claim of
     * the server's, but no room or quota check, since the sandbox already exists. A claim that cannot start now leaves
     * nothing leased: a refused job ends with its run, and one that must wait goes back to the queue with its run,
     * spending no attempt.
     *
     * @return the started attempt; empty when its run was ended or requeued instead
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<ClaimResult> claimLeased(AgentRunFence fence) {
        Optional<ReviewJob> locked =
                jobRepository.lockParentForQueuedClaim(fence.runId()).isEmpty()
                        ? Optional.empty()
                        : jobRepository.lockQueuedByRun(fence.runId(), fence.workspaceId());
        if (locked.isEmpty()) {
            // A lifecycle write holds the review or its job; the run waits for a later pull.
            runs.defer(fence, AgentRuns.Deferral.LOCKED);
            return Optional.empty();
        }
        ReviewJob job = locked.get();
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
                case PoolWait waiting -> {
                    runs.deferReviewForPool(fence);
                    yield Optional.empty();
                }
                case ClaimOutcome held
                when held == ClaimOutcome.TEAM_CHECK_FAILED -> {
                    runs.requeue(fence, AgentRuns.Charge.SPEND, TEAM_CHECK_RETRY_INTERVAL, null);
                    yield Optional.empty();
                }
                case ClaimOutcome held -> {
                    runs.requeue(fence, AgentRuns.Charge.FREE, BUDGET_HOLD_INTERVAL, AgentRunHold.BUDGET);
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
                preparation.diagnosis(objectMapper, job.getAttempt()));
        jobTelemetry.preparationFailed(job, preparation, "FAILED");
        return new TerminalClaim(job, ReviewJobStatus.FAILED);
    }

    private ClaimAttempt claimLocked(ReviewJob job, AgentRunFence fence) {
        int maxRetries = runs.capacity().reviewRetries();

        if (memberAiPolicy.isJobSuppressed(job)) return cancelErased(job);
        // The claim holds the review and job. Reuse its frozen assignments, but read every policy live.
        var assigned = assignments.load(job);
        var suppressed = memberAiPolicy.suppressedAssignment(job, assigned);
        if (suppressed == ReviewJobCancellationReason.PERSON_ATTRIBUTION_UNKNOWN) return cancelUnattributed(job);
        if (suppressed != null) return cancelErased(job);

        // A seal that chose another producer than LEGACY handed its review off and composes nothing. A lost lease that
        // queued it again ends it here, before any model, budget or composition check.
        if (ResultAdmissionService.isAdmitted(job) && job.getFeedbackProducer() != FeedbackProducer.LEGACY) {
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

        // Team work comes before every other refusal but erasure: no member's choice, budget or model may answer for a
        // review that no model may read. A refused job is cancelled, also with staged results, because an attempt that
        // only withholds still prepares its sandbox for an open practice. Only a composition, which reads no work, is
        // claimed to withhold.
        Boolean refused = refusesTeamWork(job);
        if (refused == null) {
            if (!reviewRuns.retriesExhausted(job, assignments.hasStaged(job))) return ClaimOutcome.TEAM_CHECK_FAILED;
            job.fail(Instant.now());
            job.setErrorMessage(ReviewRunKind.retriesExhausted(job));
            jobRepository.save(job);
            return new TerminalClaim(job, ReviewJobStatus.FAILED);
        }
        if (refused) {
            if (composing) return claimToWithhold(job, fence, assigned, CompositionStop.TEAM_AI_NOT_PERMITTED);
            job.cancel(
                    ReviewJobCancellationReason.TEAM_AI_NOT_PERMITTED, TeamAiPermission.NOT_PERMITTED, Instant.now());
            jobRepository.save(job);
            jobTelemetry.claimRefused("team_ai_not_permitted");
            return new TerminalClaim(job, ReviewJobStatus.CANCELLED);
        }

        if (!memberAiPolicy.permitsReview(job, assigned)) {
            if (composing) return claimToWithhold(job, fence, assigned, CompositionStop.NO_AI);
            return refuseMemberAi(job, "member_ai_declined");
        }

        ReviewStopReason replaced = reviewStart.replaceByNewerOccasion(job.getWorkspaceId(), job.getReviewId());
        if (replaced != null) {
            var reason = ReviewJobCancellationReason.forEndedReview(replaced);
            job.cancel(reason, "A newer update of the work replaced this review before it started.", Instant.now());
            jobRepository.save(job);
            jobTelemetry.claimRefused(reason.name().toLowerCase(Locale.ROOT));
            return new TerminalClaim(job, ReviewJobStatus.CANCELLED);
        }

        // Before retries, budget, model and pool: a provably obsolete review ends here, so its claim spends no sandbox,
        // capture or model call.
        ReviewStopReason ended = reviewStart.endBeforeStart(job.getWorkspaceId(), job.getReviewId());
        if (ended != null) {
            var reason = switch (ended) {
                case REPLACED -> ReviewJobCancellationReason.REPLACED;
                case STALE_ROLLOUT_REVISION -> ReviewJobCancellationReason.STALE_ROLLOUT_REVISION;
                default -> throw new IllegalStateException("A review ends before its start only as obsolete: " + ended);
            };
            job.cancel(reason, "Its review ended before it started: " + ended.name() + ".", Instant.now());
            jobRepository.save(job);
            jobTelemetry.claimRefused(reason.name().toLowerCase(Locale.ROOT));
            return new TerminalClaim(job, ReviewJobStatus.CANCELLED);
        }

        boolean retained = assignments.hasStaged(job);
        // Past the retry limit, the run still offers a lost attempt a few times, so that a review with staged results
        // can withhold what it has open. Anything else past the limit ends here.
        if (reviewRuns.retriesExhausted(job, retained)) {
            job.fail(Instant.now());
            if (ResultAdmissionService.isAdmitted(job)) {
                // Its results stay. Settlement closes the review as partial: nothing confirms each destination.
                job.setOutput(
                        objectMapper.createObjectNode().put("outcome", RefusalOutcome.COMPOSITION_UNCONFIRMED.name()));
                TransactionCallbacks.afterCommit(() -> jobTelemetry.compositionUnconfirmed(job, fence));
            } else job.setErrorMessage(ReviewRunKind.retriesExhausted(job));
            jobRepository.save(job);
            return new TerminalClaim(job, ReviewJobStatus.FAILED);
        }
        // Past the retry limit, a composition and a review with staged results withhold what is open, without a model.
        if (job.spentAttempts() > maxRetries && (composing || retained))
            return claimToWithhold(job, fence, assigned, CompositionStop.RETRIES_EXHAUSTED);

        LlmBudgetBlockReason blockReason =
                llmBudgetService.decide(job.getWorkspaceId()).forFunding(claimedFundingSource(job, assigned));
        if (blockReason != LlmBudgetBlockReason.NONE) {
            if (composing || assignments.readyToSeal(job, assigned))
                return claimToWithhold(job, fence, assigned, CompositionStop.BUDGET);
            return holdOrCancelOverBudget(job, blockReason);
        }

        // Live-revalidate the catalog binding immediately before RUNNING. Submit-time behaviour
        // stays frozen; only availability/grants and the price are refreshed, and a changed binding
        // is refused rather than silently switching the queued job to another model.
        WorkspaceModelAssignment binding = memberAiPolicy.binding(job, assigned).orElse(null);
        if (binding == null) {
            // A choice that changed after the review was admitted keeps its models from it; that is no outage.
            if (memberAiPolicy.choiceExcludesEveryReadyModel(job, assigned))
                return composing || retained
                        ? claimToWithhold(job, fence, assigned, CompositionStop.NO_AI)
                        : refuseMemberAi(job, "member_ai_choice_excludes_models");
            return composing || retained
                    ? claimToWithhold(job, fence, assigned, CompositionStop.MODEL_UNAVAILABLE)
                    : refuseUnavailableModel(job);
        }
        ConfigSnapshot snapshot = admitModels(job, binding, assigned);
        if (snapshot == null)
            return composing || retained
                    ? claimToWithhold(job, fence, assigned, CompositionStop.MODEL_UNAVAILABLE)
                    : refuseUnavailableModel(job);
        String itemKind = assigned.getFirst().item().kind().value();
        ObjectNode config = objectMapper.valueToTree(snapshot);
        ReviewPoolAdmission.Claim pool = null;
        if (!composing) {
            // The dispatch already held this review until its pool had room (ReviewPoolAdmission); the pool's lock
            // makes the check exact when two servers dispatched reviews of one pool at once.
            pool = poolAdmission.claim(snapshot.model().connectionRef(), job, fence);
            if (!pool.admitted()) return new PoolWait(fence.runId(), pool.poolId());
        }

        if (!(ResultAdmissionService.isContinuation(job)
                ? reviewStart.compose(job.getWorkspaceId(), job.getReviewId())
                : reviewStart.start(job.getWorkspaceId(), job.getReviewId()))) return cancelWithParent(job);
        if (pool != null) {
            admitToPool(job, pool.poolId());
            config.put(ReviewPoolAdmission.SESSION_LIMIT, pool.sessionLimit());
        }
        job.start(Instant.now());
        job.setConfigSnapshot(config);
        jobRepository.save(job);

        return new ClaimResult(job, fence, snapshot, itemKind);
    }

    /** Whether the team AI rule keeps the job's review from every model; null when the rule could not be read. */
    private @Nullable Boolean refusesTeamWork(ReviewJob job) {
        try {
            return memberAiPolicy.refusesTeamWork(job.getWorkspaceId(), job.getReviewId());
        } catch (RuntimeException failure) {
            log.warn(
                    "The team AI rule could not be read; the claim waits: jobId={}, failure={}",
                    job.getId(),
                    failure.getClass().getSimpleName());
            return null;
        }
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
        if (!(ResultAdmissionService.isContinuation(job)
                ? reviewStart.compose(job.getWorkspaceId(), job.getReviewId())
                : reviewStart.start(job.getWorkspaceId(), job.getReviewId()))) return cancelWithParent(job);
        job.start(Instant.now());
        // An attempt that only withholds makes no model call, so it holds no place in its pool.
        job.setCallPoolId(null);
        jobRepository.save(job);
        return new ClaimResult(
                job, fence, ConfigSnapshot.fromJson(job.getConfigSnapshot(), objectMapper), itemKind, cause);
    }

    private @Nullable ConfigSnapshot admitModels(
            ReviewJob job, WorkspaceModelAssignment binding, List<ReviewAssignmentSnapshot> assigned) {
        ConfigSnapshot snapshot;
        try {
            ConfigSnapshot submitted = ConfigSnapshot.fromJson(job.getConfigSnapshot(), objectMapper);
            if (Objects.requireNonNullElse(submitted.model().dataHandlingTier(), DataHandlingTier.UNDECLARED)
                    != binding.getDataHandlingTier())
                throw new ReviewJobStateConflictException("The frozen model is unavailable");
            if (llmAdmissionService != null) {
                var admitted = llmAdmissionService
                        .admitIfAvailable(binding)
                        .orElseThrow(() -> new LlmModelUnavailableException("The frozen model is unavailable"));
                methods.require(assigned.getFirst().practice().method(), "review", binding);
                if (!submitted.model().isAdmittedAs(admitted)) {
                    throw new ReviewJobStateConflictException("The frozen model is unavailable");
                }
                snapshot = submitted.withPriceSnapshot(
                        submitted.model().priceSnapshot() == null
                                ? admitted.price()
                                : submitted.model().priceSnapshot());
            } else {
                methods.require(assigned.getFirst().practice().method(), "review", binding);
                snapshot = submitted;
            }
        } catch (LlmModelUnavailableException | ReviewJobStateConflictException failure) {
            return null;
        }
        return snapshot;
    }

    // Queued work can outpace budget updates, so claim must recheck the cap.
    // Hold without consuming an attempt; a month rollover or raised cap can release it.
    private ClaimAttempt holdOrCancelOverBudget(ReviewJob job, LlmBudgetBlockReason blockReason) {
        Instant now = Instant.now();
        boolean tooOldToHold = job.getSubmittedAt() != null
                && Duration.between(job.getSubmittedAt(), now).compareTo(BUDGET_HOLD_MAX_JOB_AGE) > 0;
        if (tooOldToHold) {
            job.cancel(
                    ReviewJobCancellationReason.BUDGET_EXHAUSTED,
                    "Cancelled. The monthly AI budget is exceeded, and this job is more than "
                            + BUDGET_HOLD_MAX_JOB_AGE.toDays()
                            + " days old.",
                    now);
            jobRepository.save(job);
            log.info(
                    "Cancelling claim — over budget and older than {} days: jobId={}, workspaceId={}, blockReason={}",
                    BUDGET_HOLD_MAX_JOB_AGE.toDays(),
                    job.getId(),
                    job.getWorkspaceId(),
                    blockReason);
            jobTelemetry.claimRefused("budget_exhausted");
            jobTelemetry.budgetRefused();
            return new TerminalClaim(job, ReviewJobStatus.CANCELLED);
        }
        log.info(
                "Holding claim — monthly LLM budget {}: jobId={}, workspaceId={}, retryIn={}",
                blockReason == LlmBudgetBlockReason.EXHAUSTED ? "exhausted" : "unverifiable (cap set)",
                job.getId(),
                job.getWorkspaceId(),
                BUDGET_HOLD_INTERVAL);
        jobTelemetry.budgetHeld();
        return ClaimOutcome.BUDGET_HELD;
    }

    /**
     * Cancels a job that the AI choice of a person of the review does not allow. {@code telemetryReason} tells the
     * permission gate from a choice that keeps every ready model from the job.
     */
    private TerminalClaim refuseMemberAi(ReviewJob job, String telemetryReason) {
        job.cancel(
                ReviewJobCancellationReason.MEMBER_AI_DECLINED,
                "The AI choice of a person of this review does not allow it.",
                Instant.now());
        jobRepository.save(job);
        jobTelemetry.claimRefused(telemetryReason);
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

    private @Nullable UsageFundingSource claimedFundingSource(ReviewJob job, List<ReviewAssignmentSnapshot> assigned) {
        return memberAiPolicy
                .binding(job, assigned)
                .map(WorkspaceModelAssignment::getFundingSource)
                .orElse(null);
    }
}
