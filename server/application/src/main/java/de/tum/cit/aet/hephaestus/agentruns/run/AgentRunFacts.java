package de.tum.cit.aet.hephaestus.agentruns.run;

import de.tum.cit.aet.hephaestus.agentruns.spi.ReviewAttemptNumber;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * What a run's row said when it was read, for the module that owns the run's work.
 *
 * @param leaseEpoch the epoch of the run's latest claim
 * @param spentAttempts the attempts that spent a retry; a requeue that its holder did not charge spent none
 * @param availableAt when the run is next offered to a claim, or was last
 * @param hold why the run waits beyond a retry's backoff; only a queued run has one
 * @param startedAt when the run was first claimed; null before that
 */
@NamedInterface(name = "runs", propagate = false)
public record AgentRunFacts(
        UUID runId,
        AgentRunKind kind,
        AgentRunBand band,
        String concurrencyKey,
        AgentRunState state,
        int leaseEpoch,
        int spentAttempts,
        Instant availableAt,
        @Nullable AgentRunHold hold,
        @Nullable Instant deadline,
        Instant createdAt,
        @Nullable Instant startedAt) {
    /**
     * The review attempt that the run shows: the one that runs or ran last, or, while the run waits, the one that its
     * next claim takes. A run that waits is held by no attempt, so this number never says who may write for the job.
     */
    public int reviewAttempt() {
        return state == AgentRunState.QUEUED ? leaseEpoch : ReviewAttemptNumber.ofEpoch(leaseEpoch);
    }
}
