package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.connections.cleanup.ProviderResourceCleanupDispatcher;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderResourceCleanup;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import org.springframework.stereotype.Component;

/**
 * Disconnects each connection of a workspace that is being removed with the admin disconnect, keeping its credential,
 * and sends its removals at a provider before the purge releases that credential. A removal that does not finish in time
 * stays recorded under Provider resource cleanup, so a removal never leaves a provider resource behind silently.
 */
@Component
@ConditionalOnServerRole
class WorkspaceProviderResourceCleanupService implements WorkspaceProviderResourceCleanup {

    /** How long a workspace removal waits for its removals at a provider in total; each call has its own client timeout. */
    static final Duration REMOVAL_BUDGET = Duration.ofSeconds(30);

    private final ConnectionRepository connections;
    private final ConnectionLifecycle connectionLifecycle;
    private final ProviderResourceCleanupDispatcher removals;
    private final ConnectionStrategies strategies;
    private final Clock clock;

    WorkspaceProviderResourceCleanupService(
            ConnectionRepository connections,
            ConnectionLifecycle connectionLifecycle,
            ProviderResourceCleanupDispatcher removals,
            ConnectionStrategies strategies,
            Clock clock) {
        this.connections = connections;
        this.connectionLifecycle = connectionLifecycle;
        this.removals = removals;
        this.strategies = strategies;
        this.clock = clock;
    }

    @Override
    public void removeBeforePurge(long workspaceId, BooleanSupplier stillRemoving) {
        Instant deadline = clock.instant().plus(REMOVAL_BUDGET);
        for (Connection connection : connections.findByWorkspaceId(workspaceId)) {
            // A connection that a reopening added comes only from a read after the reopening committed, and this check
            // then stops before it.
            if (!stillRemoving.getAsBoolean()) return;
            ConnectionStrategy strategy = strategies.find(connection.getKind()).orElse(null);
            // Without its strategy nothing here can erase the integration's data: the purge disconnects it, and its
            // removal waits for authorization.
            if (strategy == null) continue;
            if (connection.getState() != ConnectionState.DISCONNECTED) {
                // The admin disconnect: it keeps the credential for the removal below. It also stops a sync that
                // started after the purge's guards ran.
                connectionLifecycle.disconnect(
                        connection,
                        // Its own event on each attempt: a purge that fails afterwards leaves the workspace, and the
                        // next attempt can disconnect a connection that came back.
                        new Cause(
                                "WORKSPACE_REMOVAL",
                                "SYSTEM",
                                "workspace-purge",
                                "workspace-removal-" + UUID.randomUUID(),
                                "Disconnect before the workspace removal"),
                        strategy);
            }
            // An earlier disconnect's removals run here too while their credential remains, unless one waits for
            // its next attempt: the purge then leaves it waiting for authorization.
            removals.removeNow(workspaceId, connection.getId(), deadline);
        }
    }
}
