package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig.CredentialUse;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceClosing;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRoots;
import java.time.Clock;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Changes the workspace before a new installation can take the place of this one. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class InstallationAccess {
    private final WorkspaceRoots workspaces;
    private final WorkspaceClosing closing;
    private final ConnectionRepository connections;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    private Optional<Connection> installation(long workspaceId, long connectionId) {
        return connections
                .findByIdAndWorkspaceId(connectionId, workspaceId)
                .filter(row -> row.getConfig().credentialUse() == CredentialUse.IDENTITY);
    }

    @EventListener
    public void onRemovedAtProvider(ConnectionLifecycleEvent.RemovedAtProvider event) {
        if (installation(event.workspaceId(), event.connectionId()).isPresent()) closing.close(event.workspaceId());
    }

    /** The provider's pause ends with the connection. An admin's pause and a closing stay. */
    @EventListener
    public void onDeactivated(ConnectionLifecycleEvent.Deactivated event) {
        installation(event.workspaceId(), event.connectionId())
                .filter(row -> row.getState() == ConnectionState.DISCONNECTED
                        && row.getLifecycleGeneration() == event.generation())
                .ifPresent(row -> workspaces.resume(event.workspaceId()));
    }

    @EventListener
    public void onSuspensionReported(ConnectionLifecycleEvent.SuspensionReported event) {
        var connection = installation(event.workspaceId(), event.connectionId()).orElse(null);
        if (connection == null || connection.getState() != ConnectionState.ACTIVE) return;
        if (event.suspended()) {
            workspaces.suspend(event.workspaceId());
        } else if (workspaces.resume(event.workspaceId())) {
            events.publishEvent(connection.accessRestored(true, clock.instant()));
        }
    }
}
