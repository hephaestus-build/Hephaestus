package de.tum.cit.aet.hephaestus.agentruns.run;

import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * A claim that {@link AgentRuns} granted: the holder drives the run until {@code leasedUntil} unless it renews.
 *
 * @param attempt the attempts the run spent before this claim
 * @param leasedAt the database time when this claim took the lease
 */
@NamedInterface(name = "runs", propagate = false)
public record AgentRunLease(
        UUID runId,
        long workspaceId,
        AgentRunKind kind,
        String concurrencyKey,
        int attempt,
        int epoch,
        Instant leasedAt,
        Instant leasedUntil,
        @Nullable Instant deadline) {

    public AgentRunFence fence() {
        return new AgentRunFence(runId, workspaceId, epoch);
    }
}
