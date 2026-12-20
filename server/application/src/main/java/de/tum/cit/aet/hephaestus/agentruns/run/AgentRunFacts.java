package de.tum.cit.aet.hephaestus.agentruns.run;

import java.time.Instant;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * What a run's row said when it was read, for the module that owns the run's work.
 *
 * @param leaseEpoch the epoch of the run's latest claim
 * @param startedAt when the run was first claimed; null before that
 */
@NamedInterface(name = "runs", propagate = false)
public record AgentRunFacts(
        AgentRunKind kind,
        AgentRunBand band,
        String concurrencyKey,
        AgentRunState state,
        int leaseEpoch,
        @Nullable Instant deadline,
        Instant createdAt,
        @Nullable Instant startedAt) {
    static AgentRunFacts of(AgentRun run) {
        return new AgentRunFacts(
                run.getKind(),
                run.getBand(),
                run.getConcurrencyKey(),
                run.getState(),
                run.getLeaseEpoch(),
                run.getDeadline(),
                run.getCreatedAt(),
                run.getStartedAt());
    }
}
