package de.tum.cit.aet.hephaestus.reviews.call;

import de.tum.cit.aet.hephaestus.agentruns.proxy.ProxyAttempt;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunBand;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunRef;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallBilling;
import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallScope;
import de.tum.cit.aet.hephaestus.agentruns.run.call.CallAttempt;
import de.tum.cit.aet.hephaestus.agentruns.run.call.CallSource;
import de.tum.cit.aet.hephaestus.agentruns.run.call.GatewayAttempts;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelTarget;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobCancellationReason;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobLifecycleService;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository.ReviewJobCall;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobStateConflictException;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewMemberAiPolicy;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewRunKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.TeamAiReviewCheck;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The model calls of a review job's attempt. The frozen route is no permission: each call reads the team AI rule and
 * its members' choices again, and the choices of the people who wrote what the attempt captured.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ReviewAttemptCalls implements GatewayAttempts, AttemptCallScope, AttemptCallBilling {
    private final ReviewJobRepository jobs;
    private final AgentRuns runs;
    private final ReviewSnapshotQuery reviews;
    private final ReviewMemberAiPolicy members;
    private final TeamAiReviewCheck teamAi;
    private final ReviewJobLifecycleService lifecycle;
    private final AttemptCopyReceipts receipts;
    private final ReviewRunKind reviewRuns;
    private final TransactionTemplate transactions;

    @Override
    public CallSource source() {
        return CallSource.REVIEW;
    }

    @Override
    public Claim claim(ProxyAttempt caller) {
        var job = jobs.findCall(caller.id(), caller.workspaceId()).orElse(null);
        if (job == null) return new Missing();
        if (!job.runId().equals(caller.runId())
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
        if (!teamAi.permits(attempt.workspaceId(), job.reviewId())) return Refusal.TEAM_AI_NOT_PERMITTED;
        if (!members.allows(job, model)) return Refusal.AI_CHOICE;
        // The results of a sealed review were read under the capture of the attempt that sealed it. A composition reads
        // that capture and captures nothing again.
        Integer sealed = job.admitted() ? job.admissionAttempt() : null;
        if (!receipts.writerRefusesAi(job.id(), job.workspaceId(), sealed == null ? job.attempt() : sealed))
            return null;
        return sealed == null ? Refusal.INPUTS_OUTDATED : Refusal.INPUTS_GONE;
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
    public void teamWorkRefused(CallAttempt attempt) {
        var job = job(attempt).orElse(null);
        if (job == null || job.admitted()) return;
        try {
            lifecycle.cancel(attempt.workspaceId(), job.id(), ReviewJobCancellationReason.TEAM_AI_NOT_PERMITTED);
        } catch (ReviewJobStateConflictException | EntityNotFoundException ended) {
            // The attempt ended on its own first; its settlement keeps that ending.
        }
    }

    /** Empty when the job moved to another run than the one that made the call. */
    @Override
    public Optional<Bill> bill(CallAttempt attempt, @Nullable Long practiceId) {
        return job(attempt)
                .filter(found -> found.runId().equals(attempt.runId()))
                .map(job -> new Bill(
                        job.reviewId(),
                        job.configSnapshot(),
                        // The sandbox names the practice, so only a practice of the job's own assignments is kept.
                        practiceId == null || rankIn(job.input().assignments(), practiceId) == null
                                ? null
                                : practiceId));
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
