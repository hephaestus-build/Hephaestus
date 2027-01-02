package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeam;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageUse;
import de.tum.cit.aet.hephaestus.context.connections.connection.CheckedConnect.ReconnectSource;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection.StoredToken;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.context.connections.connection.audit.ConnectionAuditRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionStrategy.ConnectFinalization;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenCheck;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Test setup follows the same rules as the aggregate. A connection ends only after it was active. The activation is
 * before every event that a test sends.
 */
public final class ConnectionFixtures {
    /** No team is connected, or the workspace is not active. */
    public static final MessageUse NO_MESSAGE_USE = new MessageUse(null, false);

    public static final MessageUse TOKEN_REFUSED = new MessageUse(null, true);

    private ConnectionFixtures() {}

    public static Connection slack(long workspace, String team) {
        return slack(workspace, new SlackConfig(team, team, null));
    }

    public static Connection slack(long workspace, SlackConfig config) {
        var app = WorkFixtures.slackApp(workspace);
        var connection = new Connection(
                workspace,
                IntegrationKind.SLACK,
                new SlackConfig(
                        config.teamId(),
                        config.botUserId(),
                        config.botTokenFingerprint(),
                        config.teamName(),
                        config.retentionDays(),
                        config.teamUrl(),
                        app.id()));
        connection.bindServer(app.serverId());
        return connection;
    }

    /** Connecting binds the server of the address. Without it, no caller gets access to the connection. */
    public static Connection outline(long workspace, String url, String team) {
        var connection = new Connection(workspace, IntegrationKind.OUTLINE, new OutlineConfig(url, team));
        connection.bindServer(WorkFixtures.outlineServer(workspace, url));
        return connection;
    }

    public static void bindServer(Connection connection, long serverId) {
        connection.bindServer(serverId);
    }

    /** As an activation does it. Without its server, no reader finds an active connection. */
    private static void registerServer(Connection connection) {
        if (connection.getServerId() != null || connection.getKind().providerType() == null) return;
        connection
                .getConfig()
                .sourceNamespace(connection.getKind())
                .flatMap(source -> WorkFixtures.registeredServer(
                        connection.getWorkspaceId(), connection.getKind().name(), source.serverUrl()))
                .ifPresent(connection::bindServer);
    }

    public static void confirmRoot(Connection connection, Connection.Root root) {
        connection.confirmRoot(root);
    }

    /**
     * A connection of a tool whose settings this server does not have, as after a downgrade. No query that loads its
     * settings works any more, also in other tests, so the caller ends with {@link #deleteUnreadable}.
     *
     * @param cleanupRequestedAt when its disconnect left something at the provider; null for an active connection
     */
    static long storeUnreadable(
            JdbcTemplate jdbc,
            ConnectionRepository connections,
            long workspaceId,
            @Nullable Instant cleanupRequestedAt) {
        Long id = jdbc.queryForObject(
                """
                INSERT INTO connection (workspace_id, kind, credentials_associated_data, state, config,
                                        provider_resource_cleanup_requested_at)
                VALUES (?, 'RETIRED', 'unreadable', ?, '{"mode":"RETIRED"}', ?) RETURNING id
                """,
                Long.class,
                workspaceId,
                cleanupRequestedAt == null ? "ACTIVE" : "DISCONNECTED",
                cleanupRequestedAt == null ? null : Timestamp.from(cleanupRequestedAt));
        assertThatThrownBy(() -> WorkFixtures.inWorkspace(workspaceId, connections::findAll))
                .hasStackTraceContaining("InvalidTypeIdException");
        return Objects.requireNonNull(id);
    }

    public static void deleteUnreadable(JdbcTemplate jdbc, long workspaceId) {
        jdbc.update("DELETE FROM connection WHERE workspace_id = ? AND kind = 'RETIRED'", workspaceId);
    }

    /** The active team as a caller outside Connections reads it, for a test that needs no stored connection. */
    public static MessageTeam messageTeam(String teamId, @Nullable String botUserId) {
        return new MessageTeam(
                1L, teamId, botUserId, new ConnectionFencingToken(1L, IntegrationKind.SLACK, 0L, 0L), null);
    }

    /** The team of this connection, whose stored messages may be used. */
    public static MessageUse messageUse(WorkspaceConnectionRef ref) {
        var team = new MessageTeam(
                ref.workspaceId(),
                Objects.requireNonNull(ref.providerAccountId()),
                null,
                new ConnectionFencingToken(ref.connectionId(), ref.kind(), 0L, 0L),
                null);
        return new MessageUse(team, false);
    }

    /** A connection that its provider removed and whose data stays until {@code eraseAfter}. */
    public static void removeAndKeepData(Connection connection, Instant eraseAfter) {
        reachState(connection, ConnectionState.DISCONNECTED);
        connection.keepDataUntil(eraseAfter);
    }

    /**
     * Both steps of a disconnect, as its endpoint runs them in the workspace: the connection ends, and then its data is
     * erased.
     */
    public static void disconnect(
            ConnectionLifecycle lifecycle,
            ConnectionErasures erasures,
            Connection connection,
            Cause cause,
            ConnectionStrategy strategy) {
        WorkFixtures.inWorkspace(connection.getWorkspaceId(), () -> {
            lifecycle.disconnect(connection, cause, strategy);
            erasures.eraseDue(connection.getWorkspaceId(), connection.getId());
            return true;
        });
    }

    public static void reachState(Connection connection, ConnectionState target) {
        boolean active = connection.getState() == ConnectionState.ACTIVE;
        if (!active && (target == ConnectionState.ACTIVE || connection.getLifecycleGeneration() == 0)) {
            connection.connect(Instant.EPOCH);
        }
        if (target == ConnectionState.ACTIVE) registerServer(connection);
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
            var checked = new ReconnectSource(
                    new BearerToken("checked", null),
                    connection.getId(),
                    new TokenCheck.Account("group", AccountType.ORG),
                    connection.getConfig());
            return WorkFixtures.inWorkspace(
                    connection.getWorkspaceId(), () -> lifecycle.connect(connection, checked, null));
        }
        return WorkFixtures.inWorkspace(
                connection.getWorkspaceId(),
                () -> lifecycle.connect(
                        connection, new ConnectFinalization.Completed(providerAccountId, null, null), null));
    }

    /** Ends a stored connection without an erasure. The caller reads the row again to use it afterwards. */
    public static void end(ConnectionLifecycle lifecycle, Connection connection) {
        WorkFixtures.inWorkspace(connection.getWorkspaceId(), () -> {
            lifecycle.replace(connection, new Cause("REPLACED", "SYSTEM", null, null, null), connection.getId());
            return true;
        });
    }

    /** The real store over these mocks, for a service under test that stores a credential. */
    public static StoreCredential storeCredential(
            ConnectionRepository connections, CredentialBundleConverter converter) {
        return new StoreCredential(
                connections,
                ConnectionsOfOrganizationFixture.organization(connections),
                new ConnectionChangeLogWriter(connections, mock(ConnectionAuditRepository.class)),
                converter,
                CredentialReaders.forTests(converter),
                event -> {});
    }

    /** Stores a token on the active connection as it is now, as after a provider that accepted it. */
    public static void storeToken(
            ReplaceToken tokens,
            ConnectionRepository connections,
            long workspaceId,
            IntegrationKind kind,
            String token) {
        var current = connections.findActive(workspaceId, kind).orElseThrow().fencingToken();
        assertThat(WorkFixtures.inWorkspace(
                        workspaceId,
                        () -> tokens.replace(
                                workspaceId,
                                new BearerToken(token, null),
                                current,
                                Cause.credentialReplaced(current.connectionId(), null))))
                .isPresent();
    }

    /** What the server offers for a reported problem, for a test of a surface that shows it. */
    public static ConnectionProblemAction actionOf(ConnectionProblemType reported, ConnectionConfig config) {
        return ConnectionProblems.action(reported, config.credentialUse());
    }

    /** As after a comparison of the stored tokens ({@link SharedTokens}). */
    public static void nameToken(Connection connection, String token) {
        connection.recordTokenDigest(TokenDigest.of(token));
    }

    /** As the previous release stored it. */
    public static void forgetToken(Connection connection) {
        ReflectionTestUtils.setField(connection, "tokenDigest", null);
    }

    /** What the comparison reads of a stored connection. */
    static StoredToken storedToken(Connection connection) {
        return new StoredToken() {
            @Override
            public long getId() {
                return Objects.requireNonNull(connection.getId());
            }

            @Override
            public long getWorkspaceId() {
                return connection.getWorkspaceId();
            }

            @Override
            public long getLifecycleGeneration() {
                return connection.fencingToken().lifecycleGeneration();
            }

            @Override
            public long getCredentialsGeneration() {
                return connection.fencingToken().credentialGeneration();
            }

            @Override
            public String getOrigin() {
                return Objects.requireNonNull(connection.getOrigin());
            }

            @Override
            public byte[] getCiphertext() {
                return Objects.requireNonNull(connection.getCredentialsEncrypted());
            }

            @Override
            public @Nullable Integer getKeyVersion() {
                return (Integer) ReflectionTestUtils.getField(connection, "credentialsKeyVersion");
            }

            @Override
            public String getCredentialsAssociatedData() {
                return (String)
                        Objects.requireNonNull(ReflectionTestUtils.getField(connection, "credentialsAssociatedData"));
            }

            @Override
            public @Nullable String getTokenDigest() {
                return connection.getTokenDigest();
            }

            @Override
            public boolean getReportedAsShared() {
                return connection.hasReported(ConnectionProblemType.CREDENTIAL_SHARED);
            }
        };
    }

    public static String digestOf(String token) {
        return TokenDigest.of(token);
    }

    public static void report(Connection connection, ConnectionProblemType type, Instant since) {
        connection.reportProblem(type, since);
    }

    /** What is reported about the connection, also when a page shows only the first or nothing. */
    public static void endProblem(Connection connection, ConnectionProblemType type) {
        connection.endProblems(type);
    }

    public static Set<ConnectionProblemType> problemsOf(Connection connection) {
        return connection.getProblems().keySet();
    }
}
