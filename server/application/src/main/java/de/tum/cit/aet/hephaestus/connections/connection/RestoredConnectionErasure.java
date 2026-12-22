package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredDisconnects;
import de.tum.cit.aet.hephaestus.connections.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationCatalog;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Ends again a connection that a database restore brought back. Its removal gives it the date of its erasure back, and
 * records the removal at the provider if the original end owed one. Its erasure disconnects it as the workspace purge
 * does: its local data is erased and its credential released in the transaction, and its provider removal is recorded.
 * The removal is tried after commit and retried until provider egress is open again; the erasure never waits for it.
 */
@Component
@Slf4j
class RestoredConnectionErasure implements RestoredDisconnects {
    /** How long an admin has to connect again a connection that the restore brought back as ended. */
    private static final Duration KEEP_DATA = Duration.ofDays(7);

    private final ConnectionRepository connections;
    private final ConnectionLifecycle connectionLifecycle;
    private final ConnectionErasures erasures;
    private final IntegrationCatalog.Registered tools;
    private final Clock clock;

    RestoredConnectionErasure(
            ConnectionRepository connections,
            ConnectionLifecycle connectionLifecycle,
            ConnectionErasures erasures,
            IntegrationCatalog.Registered tools,
            Clock clock) {
        this.connections = connections;
        this.connectionLifecycle = connectionLifecycle;
        this.erasures = erasures;
        this.tools = tools;
        this.clock = clock;
    }

    @Override
    public boolean endAgain(long workspaceId, long connectionId, Instant eraseAfter, boolean removalOwed) {
        var connection =
                connections.findByIdAndWorkspaceId(connectionId, workspaceId).orElse(null);
        return connection != null
                && connectionLifecycle.endAgain(
                        connection,
                        recovery(connectionId, "Removed again after a database restore"),
                        eraseAfter,
                        removalOwed);
    }

    @Override
    public boolean keepAgain(long workspaceId, long connectionId) {
        var connection =
                connections.findByIdAndWorkspaceId(connectionId, workspaceId).orElse(null);
        return connection != null
                && connectionLifecycle.keepAgain(connection, clock.instant().plus(KEEP_DATA));
    }

    @Override
    public boolean disconnectAgain(long workspaceId, long connectionId) {
        var connection =
                connections.findByIdAndWorkspaceId(connectionId, workspaceId).orElse(null);
        if (connection == null
                || (connection.getState() == ConnectionState.DISCONNECTED && connection.getEraseAfter() == null))
            return false;
        var cause = recovery(connectionId, "Disconnected again after a database restore");
        if (!tools.connectableKinds().contains(connection.getKind())) {
            log.warn(
                    "Restored connection of a tool that this version cannot connect ends without an erasure: kind={}, connectionId={}",
                    connection.getKind(),
                    connectionId);
            connectionLifecycle.disconnectForErasure(connection, cause);
            return true;
        }
        // Without the owners of its rows nothing can erase the connection's data, so recovery stops rather than skip
        // it.
        var ref = new WorkspaceConnectionRef(
                connection.getKind(), workspaceId, connection.getProviderAccountId(), connectionId);
        connectionLifecycle.disconnectForErasure(connection, cause, () -> erasures.erase(ref));
        return true;
    }

    private static Cause recovery(long connectionId, String detail) {
        return new Cause(
                "ERASURE_RECOVERY",
                "SYSTEM",
                "erasure-recovery",
                // A connection can be reconnected on the same row and restored again later; an earlier recovery's audit
                // row must not make this ending look recorded already.
                "erasure-recovery-" + connectionId + "-" + UUID.randomUUID(),
                detail);
    }
}
