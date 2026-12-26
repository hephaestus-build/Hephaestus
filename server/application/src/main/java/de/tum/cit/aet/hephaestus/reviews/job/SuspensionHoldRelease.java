package de.tum.cit.aet.hephaestus.reviews.job;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunHold;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionAccessRestoredEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Releases the reviews that waited for the end of a provider's suspension, in the transaction that records the end. */
@Component
@RequiredArgsConstructor
class SuspensionHoldRelease {
    private final AgentRuns runs;

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void onAccessRestored(ConnectionAccessRestoredEvent event) {
        // Only the tool of the reviewed code can hold them. Slack or Outline says nothing about its suspension.
        if (event.kind().family() == IntegrationFamily.SCM)
            runs.releaseHolds(event.workspaceId(), AgentRunHold.SOURCE_PAUSED);
    }
}
