package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy.ConnectFinalization;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/** Test setup follows the same rules as the aggregate. A connection ends only after it was active. */
public final class ConnectionFixtures {
    private ConnectionFixtures() {}

    public static void reachState(Connection connection, IntegrationState target) {
        reachState(connection, target, null);
    }

    public static void reachState(Connection connection, IntegrationState target, @Nullable String reason) {
        boolean active = connection.getState() == IntegrationState.ACTIVE;
        if (!active && (target == IntegrationState.ACTIVE || connection.getLifecycleGeneration() == 0)) {
            connection.connect(ConnectAuthority.CHECKED_AT_PROVIDER, reason);
        }
        if (target == IntegrationState.UNINSTALLED && connection.getState() == IntegrationState.ACTIVE) {
            connection.end(reason);
        }
    }

    /** Connects a stored connection as a person does who comes back from the provider. */
    public static Connection connect(ConnectionLifecycle lifecycle, Connection connection) {
        String instanceKey = Objects.requireNonNull(connection.getInstanceKey());
        return lifecycle.connect(connection, new ConnectFinalization.Completed(instanceKey, null, null), null);
    }

    /** Ends a stored connection without an erasure. The caller reads the row again to use it afterwards. */
    public static void end(ConnectionLifecycle lifecycle, Connection connection) {
        lifecycle.replace(connection, new Cause("REPLACED", "SYSTEM", null, null, null));
    }
}
