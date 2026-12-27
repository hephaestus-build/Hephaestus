package de.tum.cit.aet.hephaestus.reviews.call;

import de.tum.cit.aet.hephaestus.agentruns.gateway.GatewayLimits;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunRef;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallLimits;
import de.tum.cit.aet.hephaestus.agentruns.run.call.CallAttempt;
import de.tum.cit.aet.hephaestus.agentruns.run.call.CallSource;
import de.tum.cit.aet.hephaestus.agentruns.run.model.PracticeModelPurpose;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUsage;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository.ReviewJobCall;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewPasses;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewRunKind;
import de.tum.cit.aet.hephaestus.reviews.review.PracticeReviewProperties;
import de.tum.cit.aet.hephaestus.reviews.scan.ScanBudget;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Holds a review attempt's calls to its work: a scan's to the scan's own budget, one call at a time, and any other
 * review's to a margin over what its loop may spend.
 */
@Component
@ConditionalOnAgentRuntime
@RequiredArgsConstructor
class ReviewCallLimits implements AttemptCallLimits {
    /** How many times the loop's own budget an attempt's review calls may take before the proxy refuses them. */
    static final int WORK_MARGIN = 2;

    /** How long a call waits before it asks again for the lease that its attempt's previous call holds. */
    static final Duration LEASE_POLL = Duration.ofMillis(200);

    private final ReviewJobRepository jobs;
    private final AgentRuns runs;
    private final ReviewSnapshotQuery reviews;
    private final ScanBudget budget;
    private final GatewayLimits gatewayLimits;
    private final PracticeReviewProperties practiceReview;
    private final RunModelUsage usage;
    private final ScanCallLeases leases;

    @Override
    public CallSource source() {
        return CallSource.REVIEW;
    }

    @Override
    public Hold hold(CallAttempt attempt, Call call) {
        long workspace = attempt.workspaceId();
        var job = jobs.findCall(attempt.id(), workspace).orElseThrow(ReviewCallLimits::refused);
        var review = reviews.find(workspace, job.reviewId()).orElseThrow(ReviewCallLimits::refused);
        if (call.practiceId() != null && namesNoModel(review, call.practiceId())) throw new Refused(Reason.NO_MODEL);
        if (review.kind() != ReviewKind.SCAN) {
            requireWithinAttemptWork(
                    job, attempt, ReviewPasses.most(review.item().kind()));
            return Hold.NONE;
        }
        // The attempt's previous call holds the lease, on this replica or another; waiting for it counts against the
        // same work deadline.
        UUID lease;
        while ((lease = leases.take(job.id(), workspace).orElse(null)) == null) {
            if (!Instant.now().plus(LEASE_POLL).isBefore(call.workDeadline())) throw new Refused(Reason.WORK_TIME);
            try {
                Thread.sleep(LEASE_POLL);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new Refused(Reason.WORK_TIME, interrupted);
            }
        }
        try {
            job = jobs.findCall(job.id(), workspace).orElseThrow(ReviewCallLimits::refused);
            UUID runId = attempt.runId();
            if (runId == null
                    || !job.runId().equals(runId)
                    || !runs.isCurrent(new AgentRunRef(runId, workspace), ReviewRunKind.epoch(attempt.number())))
                throw refused();
            var cap = reviews.budgetUsd(workspace, job.reviewId()).orElseThrow(ReviewCallLimits::refused);
            // Every call of the review is in its rows, those of this attempt included; an open or unmeasured one
            // counts at its upper bound.
            var spent = budget.spent(workspace, job.reviewId());
            var assigned = job.input().assignments();
            // A practice that names no model pins no options; the job's other practices pin those of its one model.
            var options = review.practices().stream()
                    .filter(practice -> assigned.stream().anyMatch(id -> id.practiceId() == practice.practiceId()))
                    .flatMap(practice -> practice.method().models().stream())
                    .filter(bound -> bound.slot().equals(PracticeModelPurpose.REVIEW_AGENT.slot()))
                    .map(bound -> bound.model())
                    .filter(Objects::nonNull)
                    .findFirst()
                    .orElseThrow(ReviewCallLimits::refused)
                    .options();
            var context = options.get("contextWindow");
            long maximumInput = context == null ? 0 : context.asLong();
            if (maximumInput <= 0 || call.bytes() > Math.min(gatewayLimits.maxRequestBytes(), maximumInput))
                throw refused();
            // The bound that the call's ledger row holds while the call is open or unmeasured.
            var next = call.cost().at(job.configSnapshot());
            if (!spent.priced() || spent.cost().add(next).compareTo(cap) > 0) throw refused();
            if (usage.reviewAttemptWork(workspace, job.id(), attempt.number()).calls()
                    >= budget.callCap(assigned.size())) throw refused();
            UUID taken = lease;
            UUID held = job.id();
            return () -> leases.release(held, workspace, taken);
        } catch (RuntimeException | Error failure) {
            leases.release(attempt.id(), workspace, lease);
            throw failure;
        }
    }

    /** False for a practice that the review does not have: the caller names it, so it says nothing about the call. */
    private static boolean namesNoModel(ReviewSnapshot review, long practiceId) {
        return review.practices().stream()
                .anyMatch(practice -> practice.practiceId() == practiceId
                        && practice.method().models().isEmpty());
    }

    /**
     * An ordinary review's own calls take at most {@link #WORK_MARGIN} times the work that its loop may spend: the
     * model calls, output tokens and input tokens of each pass over each assigned practice. The loop holds itself to
     * its budget; this bound holds a caller that does not, so an attempt's cost never rests on its runner alone. Each
     * call already in flight may pass it once.
     */
    private void requireWithinAttemptWork(ReviewJobCall job, CallAttempt attempt, int passes) {
        // This attempt no longer holds the job: the lease refuses its call.
        UUID runId = attempt.runId();
        if (runId == null || !job.isHeldBy(runId, attempt.number())) return;
        long budgets = (long) passes * job.input().assignments().size();
        var used = usage.reviewAttemptWork(job.workspaceId(), job.id(), attempt.number());
        if (used.calls() >= WORK_MARGIN * budgets * practiceReview.practiceModelCalls()
                || used.outputTokens() >= WORK_MARGIN * budgets * practiceReview.practiceOutputTokens()
                || used.inputTokens() >= WORK_MARGIN * budgets * practiceReview.practiceInputTokens())
            throw new Refused(Reason.WORK_SPENT);
    }

    private static Refused refused() {
        return new Refused(Reason.BUDGET);
    }
}
