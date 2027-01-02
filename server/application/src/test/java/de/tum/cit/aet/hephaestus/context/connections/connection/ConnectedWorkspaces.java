package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection.GroupFacts;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection.InstallationFacts;
import de.tum.cit.aet.hephaestus.context.connections.connection.StoredConnectionQuery.StoredConnection;
import de.tum.cit.aet.hephaestus.context.connections.integrations.AuthMode;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.AccessToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceFacts;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * The real {@link StoredCredentials} over the connections that a test names, without a database and without keys. Name the
 * connections first: after that, threads can read them at the same time, as they do in the application.
 */
public final class ConnectedWorkspaces extends StoredCredentials {
    /** A connection as its row holds it. */
    public record Row(
            ConnectionFencingToken fence,
            ConnectionConfig config,
            @Nullable AccessToken token,
            @Nullable Long serverId) {
        public Row(ConnectionFencingToken fence, ConnectionConfig config, @Nullable AccessToken token) {
            this(fence, config, token, null);
        }

        public Row(ActiveConnection source, @Nullable AccessToken token) {
            this(source.fencingToken(), configOf(source), token);
        }
    }

    private final ConnectionRepository repository;
    private final Map<Long, Supplier<@Nullable Row>> rows = new HashMap<>();
    private final Map<Connection, CredentialBundle> tokens = new ConcurrentHashMap<>();
    private @Nullable Row everywhere;
    private final Map<Long, Row> beside = new HashMap<>();
    private final Set<Long> suspended = new HashSet<>();
    private final Set<Long> paused = new HashSet<>();
    private final Set<Long> ended = new HashSet<>();
    private volatile boolean recorded;
    private final AtomicInteger tokenReads = new AtomicInteger();

    public ConnectedWorkspaces() {
        this(mock(ConnectionRepository.class), mock(CredentialReader.class), mock(Workspaces.class));
    }

    private ConnectedWorkspaces(ConnectionRepository connections, CredentialReader credentials, Workspaces workspaces) {
        super(connections, credentials, workspaces);
        repository = connections;
        lenient().when(connections.findActive(anyLong(), any())).thenCallRealMethod();
        lenient()
                .when(connections.findStored(anyLong(), any()))
                .thenAnswer(call -> stored(call.getArgument(0))
                        .filter(connection -> connection.getKind().equals(call.getArgument(1)))
                        .map(StoredConnection::of)
                        .stream()
                        .toList());
        lenient()
                .when(connections.findStored(anyLong(), any(), any(ConnectionState.class)))
                .thenAnswer(call -> stored(call.getArgument(0))
                        .filter(connection -> connection.getKind().equals(call.getArgument(1)))
                        .filter(connection -> connection.getState() == call.getArgument(2))
                        .map(StoredConnection::of)
                        .stream()
                        .toList());
        lenient()
                .when(connections.findStored(anyLong(), any(), anyLong()))
                .thenAnswer(call -> stored(call.getArgument(0))
                        .filter(connection -> connection.getKind().equals(call.getArgument(1)))
                        .filter(connection -> call.getArgument(2).equals(connection.getId()))
                        .map(StoredConnection::of));
        lenient()
                .when(connections.findByWorkspaceIdAndStateAndKindIn(anyLong(), any(), any()))
                .thenAnswer(call -> {
                    Collection<IntegrationKind> kinds = call.getArgument(2);
                    return all(call.getArgument(0))
                            .filter(connection -> connection.getState() == call.getArgument(1))
                            .filter(connection -> kinds.contains(connection.getKind()))
                            .toList();
                });
        lenient()
                .when(connections.findByIdAndWorkspaceId(anyLong(), anyLong()))
                .thenAnswer(call -> all(call.getArgument(1))
                        .filter(connection -> call.getArgument(0).equals(connection.getId()))
                        .findFirst());
        lenient().when(credentials.credentialsOf(any())).thenAnswer(call -> {
            recorded = true;
            return tokenOf(call.getArgument(0));
        });
        lenient().when(credentials.readWithoutRecording(any())).thenAnswer(call -> tokenOf(call.getArgument(0)));
        lenient().when(workspaces.find(anyLong())).thenAnswer(call -> {
            long workspaceId = call.getArgument(0);
            return Optional.of(new WorkspaceFacts(
                    workspaceId,
                    "workspace-" + workspaceId,
                    "Team",
                    false,
                    suspended.contains(workspaceId) ? WorkspaceFacts.State.SUSPENDED : WorkspaceFacts.State.ACTIVE));
        });
    }

    public void connect(long workspaceId, ActiveConnection source, @Nullable String token) {
        connect(workspaceId, new Row(source, token == null ? null : new BearerToken(token, null)));
    }

    public void connect(long workspaceId, Row row) {
        connect(workspaceId, () -> row);
    }

    /** @param row answers each read of the row; null when the connection is gone */
    public void connect(long workspaceId, Supplier<@Nullable Row> row) {
        rows.put(workspaceId, row);
        ended.remove(workspaceId);
    }

    /** @param token null when the connection stores none */
    public void connect(StoredConnection connection, @Nullable String token) {
        connect(
                connection.workspaceId(),
                new Row(
                        connection.fencingToken(),
                        connection.config(),
                        token == null ? null : new BearerToken(token, null),
                        connection.serverId()));
    }

    /** Every workspace that has no row of its own has this one. */
    public ConnectedWorkspaces connectEverywhere(ActiveConnection source, String token) {
        everywhere = new Row(source, new BearerToken(token, null));
        return this;
    }

    /** A second active connection in this workspace. */
    void connectBeside(long workspaceId, ActiveConnection source) {
        beside.put(workspaceId, new Row(source, null));
    }

    public void suspend(long workspaceId) {
        suspended.add(workspaceId);
    }

    /** An admin holds the connections of this workspace. */
    public void pause(long workspaceId) {
        paused.add(workspaceId);
    }

    /** The row stays, and its next lifecycle generation begins. */
    public void disconnect(long workspaceId) {
        ended.add(workspaceId);
    }

    /** What an adapter reads of the same connections. */
    public StoredConnectionQuery query() {
        return new StoredConnectionQuery(repository, mock(ConnectionWebhooks.class));
    }

    /** Whether a read could have recorded that the credential is readable or not. */
    public boolean recorded() {
        return recorded;
    }

    /** How often a stored token was asked for. */
    public int tokenReads() {
        return tokenReads.get();
    }

    private Optional<CredentialBundle> tokenOf(Connection connection) {
        tokenReads.incrementAndGet();
        return Optional.ofNullable(tokens.get(connection));
    }

    private Stream<Connection> all(long workspaceId) {
        return Stream.concat(
                stored(workspaceId).stream(),
                Optional.ofNullable(beside.get(workspaceId)).stream().map(row -> stored(workspaceId, row)));
    }

    private Optional<Connection> stored(long workspaceId) {
        var row = rows.containsKey(workspaceId) ? rows.get(workspaceId).get() : everywhere;
        return Optional.ofNullable(row).map(found -> stored(workspaceId, found));
    }

    private Connection stored(long workspaceId, Row row) {
        var fence = row.fence();
        var connection = new Connection(workspaceId, fence.kind(), row.config());
        if (row.serverId() != null) connection.bindServer(row.serverId());
        boolean over = ended.contains(workspaceId);
        ConnectionFixtures.reachState(connection, over ? ConnectionState.DISCONNECTED : ConnectionState.ACTIVE);
        ReflectionTestUtils.setField(connection, "id", fence.connectionId());
        ReflectionTestUtils.setField(connection, "lifecycleGeneration", fence.lifecycleGeneration() + (over ? 1 : 0));
        ReflectionTestUtils.setField(connection, "credentialsGeneration", fence.credentialGeneration());
        if (paused.contains(workspaceId)) connection.pause(Instant.EPOCH, 1L);
        if (row.token() != null) {
            ReflectionTestUtils.setField(connection, "credentialsEncrypted", new byte[] {1});
            tokens.put(connection, row.token());
        }
        return connection;
    }

    private static ConnectionConfig configOf(ActiveConnection source) {
        if (IntegrationKind.GITLAB.equals(source.kind())) {
            return new GitLabConfig(
                    source.serverUrl(), GroupFacts.groupOf(source).orElseThrow(), null);
        }
        return source.authMode() == AuthMode.INSTALLATION_APP
                ? new GitHubAppConfig(InstallationFacts.installationOf(source).orElse(null), source.serverUrl())
                : new GitHubPatConfig(source.serverUrl());
    }
}
