package de.tum.cit.aet.hephaestus.agentruns.sandbox.claim;

import de.tum.cit.aet.hephaestus.agentruns.AgentCapacityProperties;
import de.tum.cit.aet.hephaestus.agentruns.metrics.AgentMetrics;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionTemplate;

class SandboxRowCleanup {

    private static final Logger log = LoggerFactory.getLogger(SandboxRowCleanup.class);

    /** The most sandboxes one tick takes back or deletes, so a backlog cannot hold the scheduler thread for long. */
    static final int BATCH = 100;

    static final List<String> REASONS = List.of("expired", "start_limit", "held", "idle");

    private final AgentSandboxRepository sandboxes;
    private final AgentSandboxes owner;
    private final AgentCapacityProperties capacity;
    private final TransactionTemplate transactions;
    private final MeterRegistry meters;

    SandboxRowCleanup(
            AgentSandboxRepository sandboxes,
            AgentSandboxes owner,
            AgentCapacityProperties capacity,
            TransactionTemplate transactions,
            MeterRegistry meters) {
        this.sandboxes = sandboxes;
        this.owner = owner;
        this.capacity = capacity;
        this.transactions = transactions;
        this.meters = meters;
        // Registered at start, so an alert on a count that is still zero has a series to read.
        meters.counter(AgentMetrics.AGENT_SANDBOX_REAPER_FAILURE);
        for (String reason : REASONS) meters.counter(AgentMetrics.AGENT_SANDBOX_REAPED, "reason", reason);
    }

    void clean() {
        try {
            retire();
            for (var row : sandboxes.findDeleting(BATCH)) owner.deleteRow(row);
        } catch (RuntimeException e) {
            meters.counter(AgentMetrics.AGENT_SANDBOX_REAPER_FAILURE).increment();
            log.atWarn()
                    .addKeyValue("event.name", "agent.sandbox.reaper.failed")
                    .addKeyValue("error.type", e.getClass().getName())
                    .setCause(e)
                    .log("Sandbox row cleanup failed and will retry");
        }
    }

    private void retire() {
        var retired = Objects.requireNonNull(transactions.execute(status -> sandboxes.retire(
                capacity.sandboxStart().toSeconds(),
                capacity.sandboxIdle().toSeconds(),
                capacity.conversationSandboxIdle().toSeconds(),
                BATCH)));
        for (var row : retired) {
            meters.counter(AgentMetrics.AGENT_SANDBOX_REAPED, "reason", row.getReason())
                    .increment();
            SandboxEvents.event(log.atInfo(), "agent.sandbox.taken_back", row)
                    .addKeyValue("sandbox.reason", row.getReason())
                    .log("Sandbox taken back; its row is deleted next");
        }
    }
}
