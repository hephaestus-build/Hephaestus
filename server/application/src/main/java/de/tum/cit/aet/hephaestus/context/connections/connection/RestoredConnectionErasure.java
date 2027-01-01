package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredDisconnects;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Ends again a connection that a database restore brought back. Its removal gives it the date of its erasure back, and
 * records the removal at the provider if the original end owed one. Its erasure disconnects it as the workspace purge
 * does: its local data is erased and its credential released in the transaction, and its removal at a provider is recorded.
 * The removal is tried after commit and retried until provider egress is open again; the erasure never waits for it.
 */
@Component
class RestoredConnectionErasure implements RestoredDisconnects {
    /** How long an admin has to connect again a connection that the restore brought back as ended. */
    private static final Duration KEEP_DATA = Duration.ofDays(7);

    private final ConnectionRepository connections;
    private final ConnectionLifecycle connectionLifecycle;
    private final ConnectionErasures erasures;
    private final Clock clock;

    RestoredConnectionErasure(
            ConnectionRepository connections,
            ConnectionLifecycle connectionLifecycle,
            ConnectionErasures erasures,
            Clock clock) {
        this.connections = connections;
        this.connectionLifecycle = connectionLifecycle;
        this.erasures = erasures;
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

    /** One transaction, also when only the stores outside the database have something to erase. */
    @Override
    @Transactional
    public boolean disconnectAgain(long workspaceId, long connectionId, Instant erasedAt) {
        var connection =
                connections.findByIdAndWorkspaceId(connectionId, workspaceId).orElse(null);
        if (connection == null) return false;
        var ref = new WorkspaceConnectionRef(
                connection.getKind(), workspaceId, connection.getProviderAccountId(), connectionId);
        if (connection.getState() == ConnectionState.DISCONNECTED && connection.getEraseAfter() == null) {
            erasures.repeatOutside(ref, erasedAt);
            return false;
        }
        var cause = recovery(connectionId, "Disconnected again after a database restore");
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
