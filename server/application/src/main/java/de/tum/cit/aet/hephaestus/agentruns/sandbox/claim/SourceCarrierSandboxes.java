package de.tum.cit.aet.hephaestus.agentruns.sandbox.claim;

import de.tum.cit.aet.hephaestus.agentruns.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.platform.errors.MaintenanceInProgressException;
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
 * A conversation sandbox that received context or repository content serves no later run: its tool user can keep the content
 * in a file or a process, and a later attempt that read it would carry no record of the source. The run's end retires
 * such a sandbox at once and requests the subject's next one, so the next turn usually finds a sandbox booted. A sandbox
 * serves one run at a time, so when its run ends, no other run is leased in it. The claim's take-back ({@link
 * AgentSandboxes.Revocation#CARRIES_SOURCE}) stays the guard for any run that did not end.
 */
@RequiredArgsConstructor
public class SourceCarrierSandboxes {

    private static final Logger log = LoggerFactory.getLogger(SourceCarrierSandboxes.class);

    private final AgentSandboxRepository rows;
    private final AgentSandboxes sandboxes;
    private final AgentRuns runs;
    private final TransactionTemplate transactions;
    private final MeterRegistry meters;

    /** Whether the sandbox received context or repository content; read in the transaction that ends its run. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean carries(AgentSandboxes.LiveSandbox sandbox) {
        return rows.carriesSource(sandbox.id(), sandbox.workspaceId());
    }

    /**
     * Retires the sandbox, if it is still live, and requests the subject's next sandbox. Call it after the run's end
     * commits, outside a transaction. A second call finds the sandbox retired and the next one requested, and changes
     * nothing. It never throws: if it fails, the next claim takes the sandbox back, and the next turn's dispatch requests
     * a sandbox.
     *
     * <p>The new sandbox is requested only below the cap, counting the retired sandbox as occupied until its claim is
     * deleted, which waits for its Pod to end: the cluster's quota counts a terminating Pod too, and a refused Pod is
     * retried only after a backoff that outlasts the slot it waits for. At the cap, the next turn waits for a slot as
     * any queued run does. A subject has at most one sandbox in deletion while its successor starts: while an earlier
     * one of the subject is still being deleted, no new sandbox is requested here. Like a dispatch pass on another
     * replica, the cap check and the request are not atomic, so a race can pass the cap by one.
     */
    public void retire(AgentSandboxes.LiveSandbox sandbox) {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("A sandbox is retired after its run's end commits");
        try {
            boolean retired = Boolean.TRUE.equals(transactions.execute(status -> {
                if (rows.lockLiveToMark(sandbox.id(), sandbox.workspaceId(), sandbox.subjectKey())
                        .isEmpty()) return false;
                sandboxes.revoke(sandbox, AgentSandboxes.Revocation.CARRIES_SOURCE);
                return true;
            }));
            // A second call finds the sandbox retired: the first one requested its successor.
            if (!retired) return;
            Integer cap = runs.capacity().turns();
            boolean room = !rows.otherDeleting(sandbox.id(), sandbox.workspaceId(), sandbox.subjectKey())
                    && (cap == null || sandboxes.live(sandbox.kind()) < cap);
            // The claim's deletion waits for the Pod to end, so it runs beside the run's end and the successor, which
            // wait for neither. It starts after the count above, which counts the retired sandbox as occupied. A
            // failure is left to the reaper (deleteRevoked).
            Thread.ofVirtual().name("sandbox-retire").start(() -> sandboxes.deleteRevoked(sandbox));
            if (room) sandboxes.ensure(sandbox.workspaceId(), sandbox.subjectKey(), sandbox.kind());
        } catch (AgentSandboxes.InactiveWorkspaceException | MaintenanceInProgressException expected) {
            log.debug("No new sandbox for a subject whose workspace stopped or whose database migrates");
        } catch (RuntimeException e) {
            meters.counter(AgentMetrics.AGENT_SANDBOX_DISPATCH_FAILURE).increment();
            log.atWarn()
                    .addKeyValue("event.name", "agent.sandbox.replacement_failed")
                    .addKeyValue(StructuredLogKeys.SUBJECT_KEY, sandbox.subjectKey())
                    .addKeyValue(StructuredLogKeys.WORKSPACE_ID, sandbox.workspaceId())
                    .addKeyValue("error.type", e.getClass().getName())
                    .setCause(e)
                    .log("A sandbox that received a source was not replaced; the next turn's dispatch requests one");
        }
    }
}
