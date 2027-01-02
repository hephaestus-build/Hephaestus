package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.StoredConnectionQuery.StoredConnection;
import de.tum.cit.aet.hephaestus.context.connections.contract.Connection.Grant;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.AccessToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.security.MissingCredentialKeyException;
import java.util.Optional;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The stored credential of a connection, for the client of its tool. No other module gets it.
 *
 * <p>Each answer is for a purpose. A workspace that is not active and a paused connection get none, and nothing is
 * decrypted for them, except for a purpose that the tool allows then or that passes the pause. An unreadable credential
 * and an ended connection leave the caller's transaction usable.
 */
@Service
@RequiredArgsConstructor
@Transactional(
        readOnly = true,
        noRollbackFor = {
            ConnectionEndedException.class,
            CredentialUnreadableException.class,
            MissingCredentialKeyException.class
        })
public class StoredCredentials {
    private final ConnectionRepository connections;
    private final CredentialReader credentials;
    private final Workspaces workspaces;

    /** No credential is read when several connections match. */
    public Optional<StoredCredential> find(long workspaceId, IntegrationKind kind, ConnectionPurpose purpose) {
        return connections.findActive(workspaceId, kind).flatMap(connection -> read(connection, purpose));
    }

    /** Check the workspace, state and client before reading this connection's credential. */
    public Optional<StoredCredential> find(
            long workspaceId, long connectionId, IntegrationKind kind, ConnectionPurpose purpose) {
        return connections
                .findByIdAndWorkspaceId(connectionId, workspaceId)
                .filter(connection -> connection.getState() == ConnectionState.ACTIVE)
                .filter(connection -> connection.getKind().equals(kind))
                .flatMap(connection -> read(connection, purpose));
    }

    /** Start a call on the named connection of this client, or stop if that connection is no longer available. */
    public StoredCredential require(
            long workspaceId, long connectionId, IntegrationKind client, ConnectionPurpose purpose) {
        return find(workspaceId, connectionId, client, purpose)
                .orElseThrow(() -> new ConnectionEndedException(workspaceId));
    }

    /** Check the client of a supplied fence before reading its credential. */
    public StoredCredential require(
            long workspaceId, ConnectionFencingToken began, IntegrationKind client, ConnectionPurpose purpose) {
        if (!client.equals(began.kind())) throw new ConnectionEndedException(workspaceId);
        return require(workspaceId, began, purpose);
    }

    /**
     * The credential for the next request of a call that began on this connection. A renewed token is followed.
     *
     * @param kind the tool of the client that asks, so no client gets the token of another tool
     * @throws ConnectionEndedException when the connection ended or was made again since the call began, or when the
     *     workspace may no longer be asked for this purpose
     */
    public StoredCredential follow(
            long workspaceId,
            IntegrationKind kind,
            long connectionId,
            long lifecycleGeneration,
            ConnectionPurpose purpose) {
        return next(
                workspaceId,
                connectionId,
                connection ->
                        connection.getKind().equals(kind) && connection.getLifecycleGeneration() == lifecycleGeneration,
                purpose);
    }

    /**
     * The credential that a call began with. A replaced token ends the call too.
     *
     * @throws ConnectionEndedException as {@link #follow}, and when the connection stores another credential since
     */
    public StoredCredential require(long workspaceId, ConnectionFencingToken began, ConnectionPurpose purpose) {
        return next(
                workspaceId,
                began.connectionId(),
                connection -> connection.fencingToken().equals(began),
                purpose);
    }

    /** Check both the client and the destination before reading the credential. */
    public Optional<BearerToken> requireToken(
            Grant grant,
            IntegrationKind client,
            ConnectionPurpose purpose,
            Predicate<StoredConnection> sameDestination) {
        return Optional.ofNullable(
                require(grant, client, purpose, sameDestination).bearer());
    }

    /** The grant must still name this client, credential and destination. */
    public StoredCredential require(
            Grant grant,
            IntegrationKind client,
            ConnectionPurpose purpose,
            Predicate<StoredConnection> sameDestination) {
        var source = grant.connection();
        if (!client.path().equals(source.tool())) throw new ConnectionEndedException(source.workspaceId());
        var began = ConnectionFencingToken.from(grant);
        return next(
                source.workspaceId(),
                began.connectionId(),
                connection -> connection.fencingToken().equals(began)
                        && sameDestination.test(StoredConnection.of(connection)),
                purpose);
    }

    private StoredCredential next(
            long workspaceId, long connectionId, Predicate<Connection> same, ConnectionPurpose purpose) {
        return connections
                .findByIdAndWorkspaceId(connectionId, workspaceId)
                .filter(connection -> connection.getState() == ConnectionState.ACTIVE)
                .filter(same)
                .flatMap(connection -> read(connection, purpose))
                .orElseThrow(() -> new ConnectionEndedException(workspaceId));
    }

    /** Whether {@link #require} would still find the connection and its credential. It decrypts nothing. */
    public boolean isCurrent(long workspaceId, ConnectionFencingToken began, ConnectionPurpose purpose) {
        return connections
                .findStored(workspaceId, began.kind(), began.connectionId())
                .filter(StoredConnection::active)
                .filter(connection -> connection.fencingToken().equals(began))
                .filter(connection -> admits(connection, purpose))
                .isPresent();
    }

    /** @throws ConnectionEndedException unless {@link #isCurrent} */
    public void requireCurrent(long workspaceId, ConnectionFencingToken began, ConnectionPurpose purpose) {
        if (!isCurrent(workspaceId, began, purpose)) throw new ConnectionEndedException(workspaceId);
    }

    /**
     * Whether the tool of this connection may be asked for this purpose now. It reads the workspace, so ask it after the
     * read of the connection: a workspace that stops between the two reads is then refused.
     */
    public boolean admits(StoredConnection connection, ConnectionPurpose purpose) {
        return admits(connection.config(), connection.paused(), connection.workspaceId(), purpose);
    }

    private boolean admits(ConnectionConfig config, boolean paused, long workspaceId, ConnectionPurpose purpose) {
        return config.purposesWhileInactive().contains(purpose)
                || ((!paused || purpose.passesPause()) && SourceConnectionReader.mayAsk(workspaces, workspaceId));
    }

    private Optional<StoredCredential> read(Connection connection, ConnectionPurpose purpose) {
        var config = connection.getConfig();
        if (!config.kind().equals(connection.getKind())) return Optional.empty();
        if (!admits(config, connection.isPaused(), connection.getWorkspaceId(), purpose)) return Optional.empty();
        return Optional.of(new StoredCredential(StoredConnection.of(connection), token(connection, purpose)));
    }

    private @Nullable AccessToken token(Connection connection, ConnectionPurpose purpose) {
        if (!connection.getConfig().credentialUse().carriesRequests()) return null;
        var stored = purpose.recordsReadability()
                ? credentials.credentialsOf(connection)
                : credentials.readWithoutRecording(connection);
        return stored.filter(AccessToken.class::isInstance)
                .map(AccessToken.class::cast)
                .orElse(null);
    }

    /**
     * The settings, the generations and the token come from one row.
     *
     * @param token null when none is stored, and for a GitHub App, which uses a token of its installation
     */
    public record StoredCredential(
            StoredConnection connection, @Nullable AccessToken token) {
        /** A client that accepts only bearer credentials must not receive an OAuth renewal secret. */
        public @Nullable BearerToken bearer() {
            return token instanceof BearerToken bearer ? bearer : null;
        }

        public StoredCredential at(Predicate<StoredConnection> sameDestination) {
            if (!sameDestination.test(connection)) throw new ConnectionEndedException(connection.workspaceId());
            return this;
        }
    }
}
