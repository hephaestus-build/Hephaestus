package de.tum.cit.aet.hephaestus.agentruns.sandbox.claim;

import de.tum.cit.aet.hephaestus.agentruns.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.platform.logging.StructuredLogKeys;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A conversation sandbox that received context and a review sandbox that served a claim cannot serve another claim.
 * The run's end retires such a sandbox at once. A sandbox
 * serves one run at a time, so when its run ends, no other run is leased in it. The claim's take-back ({@link
 * AgentSandboxes.Revocation#CARRIES_SOURCE}) stays the guard for any run that did not end.
 */
@RequiredArgsConstructor
public class SourceCarrierSandboxes {

    private static final Logger log = LoggerFactory.getLogger(SourceCarrierSandboxes.class);

    private final AgentSandboxRepository rows;
    private final AgentSandboxes sandboxes;
    private final TransactionTemplate transactions;
    private final MeterRegistry meters;

    /** Whether the sandbox received context or repository content; read in the transaction that ends its run. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean carries(AgentSandboxes.LiveSandbox sandbox) {
        return rows.carriesSource(sandbox.id(), sandbox.workspaceId());
    }

    public void retire(AgentSandboxes.LiveSandbox sandbox) {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("A sandbox is retired after its run's end commits");
        try {
            boolean retired = Boolean.TRUE.equals(transactions.execute(status -> {
                if (rows.lockLiveToMark(sandbox.id(), sandbox.workspaceId(), sandbox.subjectKey())
                        .isEmpty()) return false;
                sandboxes.revokeSourceCarrier(sandbox);
                return true;
            }));
            if (retired) sandboxes.deleteRevoked(sandbox);
        } catch (RuntimeException e) {
            meters.counter(AgentMetrics.AGENT_SANDBOX_REAPER_FAILURE).increment();
            log.atWarn()
                    .addKeyValue("event.name", "agent.sandbox.retirement_failed")
                    .addKeyValue(StructuredLogKeys.SUBJECT_KEY, sandbox.subjectKey())
                    .addKeyValue(StructuredLogKeys.WORKSPACE_ID, sandbox.workspaceId())
                    .addKeyValue("error.type", e.getClass().getName())
                    .setCause(e)
                    .log("Could not retire a sandbox that received a source");
        }
    }
}
