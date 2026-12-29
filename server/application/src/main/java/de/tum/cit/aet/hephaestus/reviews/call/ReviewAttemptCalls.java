package de.tum.cit.aet.hephaestus.reviews.call;

import de.tum.cit.aet.hephaestus.agentruns.proxy.ProxyAttempt;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunBand;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunRef;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.StaleRunException;
import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallBilling;
import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallFence;
import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallScope;
import de.tum.cit.aet.hephaestus.agentruns.run.call.CallAttempt;
import de.tum.cit.aet.hephaestus.agentruns.run.call.CallSource;
import de.tum.cit.aet.hephaestus.agentruns.run.call.GatewayAttempts;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelTarget;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobCancellationReason;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobLifecycleService;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository.ReviewJobCall;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobStateConflictException;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewMemberAiPolicy.BoardSwitchUnreadable;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewPermission;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewPermission.Later;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewPermission.May;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewPermission.Never;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewRunKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepCalls;
import de.tum.cit.aet.hephaestus.workspaces.contract.DataHandlingTier;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer.WaitReason;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The model calls of a review job's attempt. The frozen route is no permission: each call asks {@link ReviewPermission}
 * again, and reads the choices of the people who wrote what the attempt captured.
 */
@Component
@ConditionalOnServerRole
class ReviewAttemptCalls implements GatewayAttempts, AttemptCallScope, AttemptCallBilling, AttemptCallFence {
    private static final Logger log = LoggerFactory.getLogger(ReviewAttemptCalls.class);

    /** How long one send may hold its rows and its connection before the request leaves. */
    private static final Duration SEND_TIMEOUT = Duration.ofSeconds(2);

    private final ReviewJobRepository jobs;
    private final AgentRuns runs;
    private final ReviewSnapshotQuery reviews;
    private final ReviewPermission permission;
    private final RunModelRoutes routes;
    private final ReviewJobLifecycleService lifecycle;
    private final AttemptCopyReceipts receipts;
    private final ReviewRunKind reviewRuns;
    private final ReviewStepCalls stepCalls;
    private final TransactionTemplate transactions;
    private final TransactionTemplate sends;

    ReviewAttemptCalls(
            ReviewJobRepository jobs,
            AgentRuns runs,
            ReviewSnapshotQuery reviews,
            ReviewPermission permission,
            RunModelRoutes routes,
            ReviewJobLifecycleService lifecycle,
            AttemptCopyReceipts receipts,
            ReviewRunKind reviewRuns,
            ReviewStepCalls stepCalls,
            PlatformTransactionManager manager) {
        this.jobs = jobs;
        this.runs = runs;
        this.reviews = reviews;
        this.permission = permission;
        this.routes = routes;
        this.lifecycle = lifecycle;
        this.receipts = receipts;
        this.reviewRuns = reviewRuns;
        this.stepCalls = stepCalls;
        this.transactions = new TransactionTemplate(manager);
        this.sends = new TransactionTemplate(manager);
        this.sends.setTimeout((int) SEND_TIMEOUT.toSeconds());
    }

    @Override
    public CallSource source() {
        return CallSource.REVIEW;
    }

    @Override
    public Claim claim(ProxyAttempt caller) {
        var job = jobs.findCall(caller.id(), caller.workspaceId()).orElse(null);
        if (job == null) return new Missing();
        if (ReviewJob.withoutModel(job.configSnapshot())
                || !job.runId().equals(caller.runId())
                || !runs.isCurrent(new AgentRunRef(caller.runId(), caller.workspaceId()), caller.epoch()))
            return new Ended();
        return new Held(
                new CallAttempt(
                        CallSource.REVIEW,
                        job.id(),
                        ReviewRunKind.attempt(caller.epoch()),
                        caller.runId(),
                        job.workspaceId()),
                job.configSnapshot());
    }

    /** A review's composition is batch work; any other call takes the band of the review's origin. */
    @Override
    public Optional<AgentRunBand> band(CallAttempt attempt) {
        var job = job(attempt).orElse(null);
        if (job == null) return Optional.empty();
        if (job.admitted()) return Optional.of(AgentRunBand.BATCH);
        return reviews.find(job.workspaceId(), job.reviewId()).map(review -> band(review.origin()));
    }

    /** Scheduled and backfilled reviews wait behind the ones that work or a person started. */
    private static AgentRunBand band(ReviewOrigin origin) {
        return switch (origin) {
            case SCHEDULE, BACKFILL -> AgentRunBand.BACKGROUND;
            case EVENT, REQUEST, TRIAL -> AgentRunBand.BATCH;
        };
    }

    @Override
    public boolean holds(CallAttempt attempt) {
        UUID run = attempt.runId();
        return run != null
                && runs.isCurrent(new AgentRunRef(run, attempt.workspaceId()), ReviewRunKind.epoch(attempt.number()));
    }

    @Override
    public @Nullable Refusal refusal(CallAttempt attempt, ModelTarget model) {
        var job = job(attempt).orElse(null);
        if (job == null) return Refusal.AI_CHOICE;
        var refused = switch (permission.ask(new AgentRunRef(job.runId(), job.workspaceId()))) {
            case May(var models) -> serves(models, job, model) ? null : Refusal.AI_CHOICE;
            // The dispatch recheck of the run ends it for a pause.
            case Later _ -> null;
            case Never never ->
                switch (never.why()) {
                    case BOARD_REVIEWS_OFF -> Refusal.BOARD_REVIEWS_OFF;
                    // The dispatch recheck ends the run with this cause.
                    case NOT_SERVED -> null;
                    case GONE, ERASED, UNATTRIBUTED, REQUESTER_LEFT, AI_CHOICE, HIDDEN -> Refusal.AI_CHOICE;
                };
        };
        if (refused != null) return refused;
        if (!writerRefusesAi(job)) return null;
        return job.admitted() ? Refusal.INPUTS_GONE : Refusal.INPUTS_OUTDATED;
    }

    private boolean serves(Set<DataHandlingTier> models, ReviewJobCall job, ModelTarget model) {
        return !ReviewJob.withoutModel(job.configSnapshot())
                && routes.kindOf(job.workspaceId(), model)
                        .filter(models::contains)
                        .isPresent();
    }

    private boolean writerRefusesAi(ReviewJobCall job) {
        // The results of a sealed review were read under the capture of the attempt that sealed it. A composition reads
        // that capture and captures nothing again.
        Integer sealed = job.admitted() ? job.admissionAttempt() : null;
        return receipts.writerRefusesAi(job.id(), job.workspaceId(), sealed == null ? job.attempt() : sealed);
    }

    /**
     * Holds what the answer rests on until the request has left, so an erasure, a pause, and a leave or a new AI choice
     * of a person whom the review is about come before the send and refuse it, or after it. It waits for none of these
     * writers. Before it holds anything, it can wait for a write of the run's own row, such as a renewed lease.
     */
    @Override
    public Sent send(CallAttempt attempt, ModelTarget model, Runnable send) {
        UUID run = attempt.runId();
        if (run == null) return Sent.ENDED;
        var left = new AtomicBoolean();
        try {
            return sends.execute(status -> {
                // First, because only this lock can wait: the send then waits while it holds nothing, and every read
                // comes after the wait.
                runs.requireCurrent(
                        new AgentRunFence(run, attempt.workspaceId(), ReviewRunKind.epoch(attempt.number())));
                switch (permission.askHeld(new AgentRunRef(run, attempt.workspaceId()))) {
                    case Never _ -> {
                        return Sent.ENDED;
                    }
                    case Later(var reason) -> {
                        return reason == WaitReason.BUSY ? Sent.BUSY : Sent.ENDED;
                    }
                    case May(var models) -> {
                        var job = job(attempt).orElse(null);
                        if (job == null
                                || !job.isHeldBy(run, attempt.number())
                                || !serves(models, job, model)
                                || writerRefusesAi(job)) return Sent.ENDED;
                    }
                }
                left.set(true);
                send.run();
                return Sent.SENT;
            });
        } catch (StaleRunException ended) {
            return Sent.ENDED;
        } catch (DataAccessException | TransactionException | BoardSwitchUnreadable unread) {
            // The request may have left already, and a second one would be paid twice.
            if (left.get()) throw unread;
            // No answer, for example without a free connection or after the time limit: the call asks again.
            log.warn(
                    "A review's model call asks again, because its last check failed: runId={}, failure={}",
                    run,
                    unread.getClass().getSimpleName());
            return Sent.BUSY;
        }
    }

    /**
     * Puts the job back for an attempt that captures again. Each return spends a retry, so a check that refused every
     * capture would end the review at its retry limit. A call that another one's refusal ended changes nothing.
     */
    @Override
    public void inputsOutdated(CallAttempt attempt) {
        UUID run = attempt.runId();
        if (run == null) return;
        var fence = new AgentRunFence(run, attempt.workspaceId(), ReviewRunKind.epoch(attempt.number()));
        transactions.executeWithoutResult(
                status -> reviewRuns.requeue(attempt.id(), fence, AgentRuns.Charge.SPEND, Duration.ZERO, null));
    }

    /**
     * Ends the job with the rule's reason, so settlement takes the reason from the job and never from a later read of
     * the setting. An admitted job is left to its next claim, which withholds its destinations with the same cause.
     */
    @Override
    public void sharedWorkRefused(CallAttempt attempt) {
        var job = job(attempt).orElse(null);
        if (job == null || job.admitted()) return;
        try {
            lifecycle.cancel(attempt.workspaceId(), job.id(), ReviewJobCancellationReason.BOARD_REVIEWS_OFF);
        } catch (ReviewJobStateConflictException | EntityNotFoundException ended) {
            // The attempt ended on its own first; its settlement keeps that ending.
        }
    }

    /** Empty when the job moved to another run than the one that made the call. */
    @Override
    public Optional<Bill> bill(CallAttempt attempt, @Nullable PracticeSession session) {
        return job(attempt)
                .filter(found -> found.runId().equals(attempt.runId()))
                .flatMap(job -> stepCalls.bill(job, attempt.number(), session));
    }

    @Override
    public @Nullable Integer rank(CallAttempt attempt, long practiceId) {
        return job(attempt)
                .map(job -> rankIn(job.input().assignments(), practiceId))
                .orElse(null);
    }

    private Optional<ReviewJobCall> job(CallAttempt attempt) {
        return jobs.findCall(attempt.id(), attempt.workspaceId());
    }

    private static @Nullable Integer rankIn(List<ReviewAssignmentId> assigned, long practiceId) {
        for (int rank = 0; rank < assigned.size(); rank++)
            if (assigned.get(rank).practiceId() == practiceId) return rank;
        return null;
    }
}
