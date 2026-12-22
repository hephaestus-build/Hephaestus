package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.ConnectionProblemAction;
import de.tum.cit.aet.hephaestus.connections.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.access.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.connections.connection.audit.ConnectionAuditRepository;
import de.tum.cit.aet.hephaestus.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy.ConnectFinalization;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy.ConnectInitiation.ReconnectSource;
import java.time.Instant;
import java.util.Set;

/**
 * Test setup follows the same rules as the aggregate. A connection ends only after it was active. The activation is
 * before every event that a test sends.
 */
public final class ConnectionFixtures {
    private ConnectionFixtures() {}

    /** A connection that its provider removed and whose data stays until {@code eraseAfter}. */
    public static void removeAndKeepData(Connection connection, Instant eraseAfter) {
        reachState(connection, ConnectionState.DISCONNECTED);
        connection.keepDataUntil(eraseAfter);
    }

    /** Both steps of a disconnect, as its endpoint runs them: the connection ends, and then its data is erased. */
    public static void disconnect(
            ConnectionLifecycle lifecycle,
            ConnectionErasures erasures,
            Connection connection,
            Cause cause,
            ConnectionStrategy strategy) {
        lifecycle.disconnect(connection, cause, strategy);
        erasures.eraseDue(connection.getWorkspaceId(), connection.getId());
    }

    public static void reachState(Connection connection, ConnectionState target) {
        boolean active = connection.getState() == ConnectionState.ACTIVE;
        if (!active && (target == ConnectionState.ACTIVE || connection.getLifecycleGeneration() == 0)) {
            connection.connect(ConnectAuthority.CHECKED_AT_PROVIDER, Instant.EPOCH);
        }
        if (target == ConnectionState.DISCONNECTED && connection.getState() == ConnectionState.ACTIVE) {
            connection.end();
        }
    }

    /**
     * Connects a stored connection as a person does who comes back from the provider. A GitHub token names no account, so
     * its connection connects as an admin does whose credential the provider accepted.
     */
    public static Connection connect(ConnectionLifecycle lifecycle, Connection connection) {
        String providerAccountId = connection.getProviderAccountId();
        if (providerAccountId == null) {
            var checked = new ReconnectSource(new BearerToken("checked", null), connection.getId());
            return lifecycle.connect(connection, checked, null);
        }
        return lifecycle.connect(connection, new ConnectFinalization.Completed(providerAccountId, null, null), null);
    }

    /** Ends a stored connection without an erasure. The caller reads the row again to use it afterwards. */
    public static void end(ConnectionLifecycle lifecycle, Connection connection) {
        lifecycle.replace(connection, new Cause("REPLACED", "SYSTEM", null, null, null));
    }

    /** The real store over these mocks, for a service under test that stores a credential. */
    public static StoreCredential storeCredential(
            ConnectionRepository connections, CredentialBundleConverter converter) {
        return new StoreCredential(connections, mock(ConnectionAuditRepository.class), converter, event -> {});
    }

    /** Stores a token on the active connection as it is now, as after a provider that accepted it. */
    public static void storeToken(
            ReplaceToken tokens,
            ConnectionRepository connections,
            long workspaceId,
            IntegrationKind kind,
            String token) {
        var current = connections.findActive(workspaceId, kind).orElseThrow().fencingToken();
        assertThat(tokens.replace(
                        workspaceId,
                        kind,
                        new BearerToken(token, null),
                        current,
                        Cause.credentialReplaced(current.connectionId(), null)))
                .isPresent();
    }

    /** What the server offers for a reported problem, for a test of a surface that shows it. */
    public static ConnectionProblemAction actionOf(ConnectionProblemType reported, ConnectionConfig config) {
        return ConnectionProblems.action(reported, config.credentialUse());
    }

    public static void report(Connection connection, ConnectionProblemType type, Instant since) {
        connection.reportProblem(type, since);
    }

    /** What is reported about the connection, also when a page shows only the first or nothing. */
    public static Set<ConnectionProblemType> problemsOf(Connection connection) {
        return connection.getProblems().keySet();
    }
}
