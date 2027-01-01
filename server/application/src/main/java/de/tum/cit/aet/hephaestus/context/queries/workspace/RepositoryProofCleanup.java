package de.tum.cit.aet.hephaestus.context.queries.workspace;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionAccessRestoredEvent;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycleEvent;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemChangedEvent;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ToolRepositoryAccess;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Deletes the stored readers of repositories in the transaction that ends the access which proved them. It decides about
 * no access: a proof of an earlier access already does not count in the proof view of its tool. It is the first
 * listener, because the others lock reviews and sandboxes, and a transaction that ends a public proof locks the monitor
 * before them.
 */
@Component
@RequiredArgsConstructor
class RepositoryProofCleanup {
    private final List<ToolRepositoryAccess> tools;

    @EventListener
    @Order(Ordered.HIGHEST_PRECEDENCE)
    @Transactional(propagation = Propagation.MANDATORY)
    public void onProblemChanged(ConnectionProblemChangedEvent event) {
        if (event.problem().stopsSync()) settle(event.workspaceId(), event.connectionId(), event.kind());
    }

    /** Also published for a new credential of an active connection. */
    @EventListener
    @Order(Ordered.HIGHEST_PRECEDENCE)
    @Transactional(propagation = Propagation.MANDATORY)
    public void onAccessRestored(ConnectionAccessRestoredEvent event) {
        settle(event.workspaceId(), event.connectionId(), event.kind());
    }

    @EventListener
    @Order(Ordered.HIGHEST_PRECEDENCE)
    @Transactional(propagation = Propagation.MANDATORY)
    public void onDeactivated(ConnectionLifecycleEvent.Deactivated event) {
        settle(event.workspaceId(), event.connectionId(), event.kind());
    }

    private void settle(long workspaceId, long connectionId, IntegrationKind kind) {
        if (kind.family() == IntegrationFamily.SCM) tools.forEach(tool -> tool.settleProofs(workspaceId, connectionId));
    }
}
