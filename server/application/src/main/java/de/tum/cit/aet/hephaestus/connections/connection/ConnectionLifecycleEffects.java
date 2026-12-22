package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.connections.api.ConnectionLifecycleEvent;
import de.tum.cit.aet.hephaestus.workspaces.event.AgentContextChangedEvent;
import org.springframework.context.ApplicationEventPublisher;

final class ConnectionLifecycleEffects {
    private final ApplicationEventPublisher eventPublisher;

    ConnectionLifecycleEffects(ApplicationEventPublisher eventPublisher) {
        this.eventPublisher = eventPublisher;
    }

    /** Tells the provider adapters inside the transaction of the change, so a rollback drops the event. */
    void activated(Connection connection) {
        eventPublisher.publishEvent(new ConnectionLifecycleEvent.Activated(
                connection.getId(), connection.getWorkspaceId(), connection.getKind()));
    }

    /** As {@link #activated}. */
    void deactivated(Connection connection) {
        long workspaceId = connection.getWorkspaceId();
        eventPublisher.publishEvent(
                new ConnectionLifecycleEvent.Deactivated(connection.getId(), workspaceId, connection.getKind()));
        // GitHub, GitLab, Slack or Outline: a running Hephaestus turn may hold what the connection made readable.
        eventPublisher.publishEvent(new AgentContextChangedEvent(workspaceId));
    }
}
