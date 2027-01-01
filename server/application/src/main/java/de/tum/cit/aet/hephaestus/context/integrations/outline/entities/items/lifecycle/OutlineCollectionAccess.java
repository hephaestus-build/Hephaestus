package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.lifecycle;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionAccessRestoredEvent;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycleEvent;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemChangedEvent;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineMembershipRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Withdraws collection proofs while the change still holds the connection, before any new catalog can be stored. */
@Component
@RequiredArgsConstructor
class OutlineCollectionAccess {
    private final OutlineCollectionRepository collections;
    private final OutlineMembershipRepository memberships;

    /** Includes a replacement key on an active connection. */
    @EventListener
    @Order(Ordered.HIGHEST_PRECEDENCE)
    @Transactional(propagation = Propagation.MANDATORY)
    public void onAccessRestored(ConnectionAccessRestoredEvent event) {
        withdraw(event.workspaceId(), event.connectionId(), event.kind());
    }

    @EventListener
    @Order(Ordered.HIGHEST_PRECEDENCE)
    @Transactional(propagation = Propagation.MANDATORY)
    public void onDeactivated(ConnectionLifecycleEvent.Deactivated event) {
        withdraw(event.workspaceId(), event.connectionId(), event.kind());
    }

    @EventListener
    @Order(Ordered.HIGHEST_PRECEDENCE)
    @Transactional(propagation = Propagation.MANDATORY)
    public void onProblemChanged(ConnectionProblemChangedEvent event) {
        if (event.problem().stopsSync()) withdraw(event.workspaceId(), event.connectionId(), event.kind());
    }

    private void withdraw(long workspaceId, long connectionId, IntegrationKind kind) {
        if (!IntegrationKind.OUTLINE.equals(kind)) return;
        collections
                .findLockedByWorkspaceIdAndConnectionIdOrderByIdAsc(workspaceId, connectionId)
                .forEach(collection -> {
                    memberships.delete(collection);
                    collection.revokeAccess();
                });
    }
}
