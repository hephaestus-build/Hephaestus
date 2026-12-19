package de.tum.cit.aet.hephaestus.agentruns.sandbox.claim;

import de.tum.cit.aet.hephaestus.agentruns.metrics.AgentMetrics;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The sandbox rows by kind, state and claim phase, as gauges. The reaper writes them each pass from the rows and the
 * claim list that it reads anyway, before the pass changes anything. The claim phase tells a sandbox that runs from one
 * whose Pod exited or whose claim is gone, which the row's state alone does not. A failed pass keeps the last values.
 */
final class SandboxCensus {

    /** Where a row's claim is, in the claim list that the pass read. */
    enum ClaimPhase {
        /** Listed, and its Pod has not reached a terminal phase. */
        RUNNING,
        /** Listed with {@code Finished=True}: its Pod exited. */
        FINISHED,
        /** Not listed: not created yet, being deleted, or gone. */
        MISSING;

        String value() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    record Slot(AgentSandboxKind kind, AgentSandboxState state, ClaimPhase claim) {}

    private final Map<Slot, AtomicLong> gauges = new HashMap<>();

    SandboxCensus(MeterRegistry meters) {
        // Every series exists from the start, so an alert on a state that is still empty has a series to read.
        for (AgentSandboxKind kind : AgentSandboxKind.values()) {
            for (AgentSandboxState state : AgentSandboxState.values()) {
                for (ClaimPhase claim : ClaimPhase.values()) {
                    var count = new AtomicLong();
                    gauges.put(new Slot(kind, state, claim), count);
                    Gauge.builder(AgentMetrics.AGENT_SANDBOX_SANDBOXES, count, AtomicLong::get)
                            .description("Sandbox rows by kind, state and the phase of their claim")
                            .tag("kind", kind.value())
                            .tag("state", state.name().toLowerCase(Locale.ROOT))
                            .tag("claim", claim.value())
                            // The registry must own the value, or the series reads NaN after a garbage collection.
                            .strongReference(true)
                            .register(meters);
                }
            }
        }
    }

    void record(List<AgentSandboxRepository.SandboxRow> rows, List<SandboxClaims.ListedClaim> listed) {
        var counts = count(rows, listed);
        gauges.forEach((slot, gauge) -> gauge.set(counts.getOrDefault(slot, 0L)));
    }

    static Map<Slot, Long> count(List<AgentSandboxRepository.SandboxRow> rows, List<SandboxClaims.ListedClaim> listed) {
        Map<String, Boolean> finished = new HashMap<>();
        for (var claim : listed) finished.merge(claim.name(), claim.finished(), Boolean::logicalOr);
        Map<Slot, Long> counts = new HashMap<>();
        for (var row : rows) {
            Boolean claim = finished.get(row.getClaimName());
            var phase = claim == null ? ClaimPhase.MISSING : claim ? ClaimPhase.FINISHED : ClaimPhase.RUNNING;
            counts.merge(
                    new Slot(AgentSandboxKind.valueOf(row.getKind()), AgentSandboxState.valueOf(row.getState()), phase),
                    1L,
                    Long::sum);
        }
        return counts;
    }
}
