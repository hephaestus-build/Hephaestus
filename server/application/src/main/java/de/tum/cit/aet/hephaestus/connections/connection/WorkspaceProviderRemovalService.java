package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.TransitionRequest;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderRemoval;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import org.springframework.stereotype.Component;

/**
 * Disconnects each connection of a workspace that is being removed with the admin disconnect, keeping its credential,
 * and sends its provider removals before the purge releases that credential. A removal that does not finish in time
 * stays recorded under Provider removals, so a removal never leaves a provider resource behind silently.
 */
@Component
@ConditionalOnServerRole
class WorkspaceProviderRemovalService implements WorkspaceProviderRemoval {

    /** How long a workspace removal waits for its provider removals in total; each call has its own client timeout. */
    static final Duration REMOVAL_BUDGET = Duration.ofSeconds(30);

    private final ConnectionRepository connections;
    private final ConnectionLifecycle connectionLifecycle;
    private final ProviderTeardown teardown;
    private final Map<IntegrationKind, ConnectionStrategy> strategies = new EnumMap<>(IntegrationKind.class);
    private final Clock clock;

    WorkspaceProviderRemovalService(
            ConnectionRepository connections,
            ConnectionLifecycle connectionLifecycle,
            ProviderTeardown teardown,
            List<ConnectionStrategy> strategyBeans,
            Clock clock) {
        this.connections = connections;
        this.connectionLifecycle = connectionLifecycle;
        this.teardown = teardown;
        strategyBeans.forEach(strategy -> strategies.put(strategy.kind(), strategy));
        this.clock = clock;
    }

    @Override
    public void removeBeforePurge(long workspaceId, BooleanSupplier stillRemoving) {
        Instant deadline = clock.instant().plus(REMOVAL_BUDGET);
        for (Connection connection : connections.findByWorkspaceId(workspaceId)) {
            // A connection that a reopening added comes only from a read after the reopening committed, and this check
            // then stops before it.
            if (!stillRemoving.getAsBoolean()) return;
            ConnectionStrategy strategy = strategies.get(connection.getKind());
            // Without its strategy nothing here can erase the integration's data: the purge disconnects it, and its
            // removal waits for authorization.
            if (strategy == null) continue;
            if (connection.getState() != IntegrationState.UNINSTALLED) {
                // The admin disconnect: it keeps the credential for the teardown below. A sync that started after
                // the purge's guards ran stops the removal with its cancellation requested, and the owner tries again.
                connectionLifecycle.disconnect(
                        connection,
                        // Its own event, new on each attempt: a purge that fails afterwards leaves the workspace, and a
                        // reconnected connection must disconnect again on the next attempt. The audit's unique key
                        // holds the connection, and its correlation column has 64 characters.
                        new TransitionRequest(
                                IntegrationState.UNINSTALLED,
                                "WORKSPACE_REMOVAL",
                                "SYSTEM",
                                "workspace-purge",
                                "workspace-removal-" + UUID.randomUUID(),
                                "Disconnect before the workspace removal"),
                        strategy);
            }
            // An earlier disconnect's removals run here too while their credential remains, unless one waits for
            // its next attempt: the purge then leaves it waiting for authorization.
            teardown.tearDownNow(workspaceId, connection.getId(), deadline);
        }
    }
}
