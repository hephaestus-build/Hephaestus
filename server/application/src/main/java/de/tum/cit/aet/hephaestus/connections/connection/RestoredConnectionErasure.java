package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredDisconnects;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.TransitionRequest;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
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
    private final Map<IntegrationKind, ConnectionStrategy> strategies = new EnumMap<>(IntegrationKind.class);

    RestoredConnectionErasure(
            ConnectionRepository connections,
            ConnectionLifecycle connectionLifecycle,
            List<ConnectionStrategy> strategies) {
        this.connections = connections;
        this.connectionLifecycle = connectionLifecycle;
        for (ConnectionStrategy strategy : strategies) this.strategies.put(strategy.kind(), strategy);
    }

    @Override
    public boolean disconnectAgain(long workspaceId, long connectionId) {
        var connection =
                connections.findByIdAndWorkspaceId(connectionId, workspaceId).orElse(null);
        if (connection == null || connection.getState() == IntegrationState.UNINSTALLED) return false;
        ConnectionStrategy strategy = strategies.get(connection.getKind());
        if (strategy == null && connection.getKind().readerOnly()) {
            log.warn(
                    "Skipped restored disconnect: reason=readerOnly, kind={}, connectionId={}",
                    connection.getKind(),
                    connectionId);
            return false;
        }
        // Without its strategy nothing can erase the connection's data, so recovery stops rather than skip it.
        if (strategy == null) throw new IllegalStateException("No strategy can erase this connection's data");
        var disconnected = connectionLifecycle.disconnectForErasure(
                connection,
                new TransitionRequest(
                        IntegrationState.UNINSTALLED,
                        "ERASURE_RECOVERY",
                        "SYSTEM",
                        "erasure-recovery",
                        // A connection can be reconnected on the same row and restored again later; an earlier
                        // recovery's audit row must not make this transition look recorded already.
                        "erasure-recovery-" + connectionId + "-" + UUID.randomUUID(),
                        "Disconnected again after a database restore"),
                () -> strategy.eraseLocalData(new IntegrationRef(
                        connection.getKind(), workspaceId, connection.getInstanceKey(), connectionId)));
        if (disconnected.getState() != IntegrationState.UNINSTALLED)
            throw new IllegalStateException("The connection is still connected after its erasure");
        return true;
    }
}
