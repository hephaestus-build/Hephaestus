package de.tum.cit.aet.hephaestus.reviews.job;

import de.tum.cit.aet.hephaestus.agentruns.AgentCapacityProperties;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ProviderOutage;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUsage;
import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Review attempts that a model provider outage stopped. An outage is not the review's fault, so such an attempt goes
 * back to the queue with the backoff of its number and spends no retry. A measurement waits at most the outage window
 * from its first admission by its model pool. Past
 * its bound, the review ends as provider-unavailable and makes no claim about the work. Each requeue counts under its
 * cause, so a sustained outage stays visible.
 */
@Component
@ConditionalOnServerRole
@NamedInterface(name = "jobs", propagate = false)
public class ProviderOutages {

    private static final Logger log = LoggerFactory.getLogger(ProviderOutages.class);

    private final ReviewRunKind reviewRuns;
    private final RunModelUsage usage;
    private final AgentCapacityProperties capacity;
    private final Map<ProviderOutage, Counter> requeued = new EnumMap<>(ProviderOutage.class);

    ProviderOutages(
            ReviewRunKind reviewRuns, RunModelUsage usage, AgentCapacityProperties capacity, MeterRegistry meters) {
        this.reviewRuns = reviewRuns;
        this.usage = usage;
        this.capacity = capacity;
        for (ProviderOutage outage : ProviderOutage.values())
            requeued.put(outage, ReviewAttemptResults.infraRetryCounter(meters, outage.tag()));
    }

    /**
     * Requeues a measuring attempt that a provider outage stopped.
     *
     * @return false when the review is past its outage window, so the caller ends it as provider-unavailable; true when
     *     the attempt was requeued or no longer held its job
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean awaitMeasurement(ReviewJob job, AgentRunFence claim, ProviderOutage outage) {
        if (!withinWindow(job)) return false;
        requeue(job.getId(), claim, outage, backoff(claim));
        return true;
    }

    /**
     * The outage that the claim's newest failed model call shows; null when none failed or the call was answered.
     */
    public @Nullable ProviderOutage outageOf(AgentRunFence claim) {
        return usage.latestOutage(claim.workspaceId(), claim.runId(), claim.epoch());
    }

    boolean hasFailedCall(AgentRunFence claim) {
        return usage.latestFailure(claim.workspaceId(), claim.runId(), claim.epoch()) != null;
    }

    /** The retry backoff of the attempt's number: no retry is spent, so the spent count would not grow it. */
    private static Duration backoff(AgentRunFence claim) {
        return AgentRuns.backoff(ReviewRunKind.attempt(claim.epoch()) + 1);
    }

    /**
     * Whether the review is still inside its outage window, counted from its pool's first admission, so a review that
     * waited its turn for a busy pool keeps its whole window. A job that no pool admitted yet counts from its submission.
     */
    boolean withinWindow(ReviewJob job) {
        Instant from = job.getAdmittedAt() != null ? job.getAdmittedAt() : job.getSubmittedAt();
        return Instant.now().isBefore(from.plus(capacity.modelOutageWindow()));
    }

    private boolean requeue(UUID jobId, AgentRunFence claim, ProviderOutage outage, Duration wait) {
        if (!reviewRuns.requeue(jobId, claim, AgentRuns.Charge.FREE, wait, null)) return false;
        counted(jobId, claim, outage, wait);
        return true;
    }

    /** Counts the free requeue once it commits, so a sustained outage stays visible. */
    private void counted(UUID jobId, AgentRunFence claim, ProviderOutage outage, Duration wait) {
        TransactionCallbacks.afterCommit(Objects.requireNonNull(requeued.get(outage))::increment);
        log.warn(
                "Requeuing job {} ({}): the model provider is unavailable, so attempt {} spends no retry and the next"
                        + " waits {}",
                jobId,
                outage.tag(),
                ReviewRunKind.attempt(claim.epoch()),
                wait);
    }
}
