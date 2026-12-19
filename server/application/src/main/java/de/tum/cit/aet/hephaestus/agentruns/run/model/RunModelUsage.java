package de.tum.cit.aet.hephaestus.agentruns.run.model;

import de.tum.cit.aet.hephaestus.agentruns.usage.ModelCallFailure;
import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** What a run's model calls did, as AI Models' ledger recorded them. */
public interface RunModelUsage {
    /** The last model call of the run's attempt that failed; {@code null} when none failed. */
    @Nullable
    ModelCallFailure latestFailure(long workspaceId, UUID runId, int epoch);

    /**
     * The outage that the attempt's last failed call shows; {@code null} when no call failed or the last failure was
     * an answer. A sandbox reports "no reply" also for a call that the provider answered with an error, so only this
     * record of the call tells an outage apart.
     */
    default @Nullable ProviderOutage latestOutage(long workspaceId, UUID runId, int epoch) {
        var failure = latestFailure(workspaceId, runId, epoch);
        return failure == null ? null : ProviderOutage.of(failure);
    }

    /**
     * The outage that the last call of one claim of a mentor attempt shows, by the rule of {@link ProviderOutage#of};
     * {@code null} when that call did not fail, when its failure was an answer, or when the claim made no call. It is
     * also {@code null} for {@link ModelCallFailure#UPSTREAM_PAUSED}, because that row does not say whether the provider
     * or our own capacity ended the call. A mentor attempt has no run, so its calls are read by the attempt and the
     * number of its claim.
     */
    @Nullable
    ProviderOutage latestMentorAttemptOutage(long workspaceId, UUID attemptId, int attempt);

    /**
     * What a conversation turn attempt's ended calls cost; {@code null} when it made no call or one of its calls has no
     * price.
     */
    @Nullable
    BigDecimal turnAttemptCost(long workspaceId, UUID turnId, int attempt);

    /** The calls that a review job's attempt made on the review's own model, open or ended, measured or not. */
    AttemptWork reviewAttemptWork(long workspaceId, UUID jobId, int attempt);

    /** How many calls a mentor attempt made in one epoch of its lease, open or ended, measured or not. */
    long mentorAttemptCalls(long workspaceId, UUID attemptId, int leaseEpoch);

    /**
     * What the model calls for each review used, by review, source and attempt in this order. An attempt without a call
     * has no entry.
     */
    List<ReviewCallUsage> reviewUsage(long workspaceId, Set<UUID> reviewIds);

    /** What the model calls for a review cost until now. */
    ReviewSpend reviewSpend(long workspaceId, UUID reviewId);
}
