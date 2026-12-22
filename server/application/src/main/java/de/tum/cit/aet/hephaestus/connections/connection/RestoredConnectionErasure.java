package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredDisconnects;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderNames;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Disconnects again a connection that a database restore brought back, as the workspace purge disconnects its
 * connections: its local data is erased and its credential released in the transaction, and its provider removal is
 * recorded. The removal is tried after commit and retried until provider egress is open again; erasure never waits for
 * it.
 */
@Component
@Slf4j
class RestoredConnectionErasure implements RestoredDisconnects {
    private final ConnectionRepository connections;
    private final ConnectionLifecycle connectionLifecycle;
    private final ProviderNames.Registered tools;
    private final ConnectionStrategies strategies;

    RestoredConnectionErasure(
            ConnectionRepository connections,
            ConnectionLifecycle connectionLifecycle,
            ConnectionStrategies strategies,
            ProviderNames.Registered tools) {
        this.connections = connections;
        this.connectionLifecycle = connectionLifecycle;
        this.tools = tools;
        this.strategies = strategies;
    }

    @Override
    public boolean disconnectAgain(long workspaceId, long connectionId) {
        var connection =
                connections.findByIdAndWorkspaceId(connectionId, workspaceId).orElse(null);
        if (connection == null || connection.getState() == IntegrationState.UNINSTALLED) return false;
        var cause = new Cause(
                "ERASURE_RECOVERY",
                "SYSTEM",
                "erasure-recovery",
                "erasure-recovery-" + connectionId + "-" + UUID.randomUUID(),
                "Disconnected again after a database restore");
        if (!tools.connectableKinds().contains(connection.getKind())) {
            log.warn(
                    "Restored connection of a tool that this version cannot connect ends without an erasure: kind={}, connectionId={}",
                    connection.getKind(),
                    connectionId);
            connectionLifecycle.disconnectForErasure(connection, cause);
            return true;
        }
        // Without its strategy nothing can erase the connection's data, so recovery stops rather than skip it.
        ConnectionStrategy strategy = strategies.require(connection.getKind());
        var ref = new IntegrationRef(connection.getKind(), workspaceId, connection.getInstanceKey(), connectionId);
        connectionLifecycle.disconnectForErasure(connection, cause, () -> strategy.eraseLocalData(ref));
        return true;
    }
}
