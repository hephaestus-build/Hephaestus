package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * What the adapter of a tool reads of its own connections. The stored settings stay inside Connections.
 *
 * <p>Some questions start from an account at the provider, or from data that outlives the connection: a removed
 * connection keeps its data until the erasure.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class StoredConnectionQuery {
    private final ConnectionRepository connections;

    /** The connection that is active now. */
    public Optional<StoredConnection> findActive(long workspaceId, IntegrationKind kind) {
        return connections.findActive(workspaceId, kind).map(StoredConnectionQuery::read);
    }

    /** The connection that the reference names, if it is active. */
    public Optional<StoredConnection> findActive(WorkspaceConnectionRef ref) {
        return connections
                .findByIdAndWorkspaceId(ref.connectionId(), ref.workspaceId())
                .filter(connection -> connection.getKind() == ref.kind())
                .filter(connection -> connection.getState() == ConnectionState.ACTIVE)
                .map(StoredConnectionQuery::read);
    }

    /** The connection whose data is stored: the active one, or the latest removed one that waits for its erasure. */
    public Optional<StoredConnection> findStored(long workspaceId, IntegrationKind kind) {
        return findActive(workspaceId, kind)
                .or(() -> connections.findViewsAwaitingErasure(workspaceId, kind).stream()
                        .findFirst()
                        .flatMap(removed -> connections.findByIdAndWorkspaceId(removed.id(), workspaceId))
                        .map(StoredConnectionQuery::read));
    }

    /** The workspace of the only active connection to this account. Two of them name no workspace. */
    public Optional<Long> findActiveWorkspaceId(IntegrationKind kind, String providerAccountId) {
        return only(connections.findWorkspaceIdsByKindAndProviderAccountIdAndState(
                kind, providerAccountId, ConnectionState.ACTIVE, Limit.of(2)));
    }

    /** The only workspace that still stores the data of a removed connection to this account. */
    public Optional<Long> findWorkspaceIdAwaitingErasure(IntegrationKind kind, String providerAccountId) {
        return only(connections.findWorkspaceIdsAwaitingErasure(kind, providerAccountId));
    }

    private static Optional<Long> only(List<Long> workspaceIds) {
        return workspaceIds.size() == 1 ? Optional.of(workspaceIds.getFirst()) : Optional.empty();
    }

    public List<Long> findWorkspaceIdsAwaitingErasure(IntegrationKind kind) {
        return connections.findWorkspaceIdsAwaitingErasure(kind);
    }

    /** The workspaces that ever had a connection to one of these accounts, in any state. */
    public List<AccountWorkspace> findWorkspacesOfAccounts(
            IntegrationKind kind, Collection<String> providerAccountIds) {
        return connections.findWorkspacesOfAccounts(kind, providerAccountIds);
    }

    /** When the workspace's latest connection whose data is still stored was removed. */
    public Optional<Instant> findRemovedAt(long workspaceId, IntegrationKind kind) {
        return Optional.ofNullable(connections.findRemovedAt(workspaceId, kind));
    }

    /** Since when the provider refuses the credential. An earlier release did not record the time. */
    public Optional<Instant> findCredentialRefusedSince(long workspaceId, IntegrationKind kind) {
        return connections.findSummaryRows(workspaceId).stream()
                .filter(row -> row.kind() == kind)
                .flatMap(row -> row.problems().stream()
                        .filter(problem -> problem.type() == ConnectionProblemType.CREDENTIAL_REFUSED)
                        .map(problem -> Objects.requireNonNullElse(problem.since(), row.updatedAt())))
                .findFirst();
    }

    private static StoredConnection read(Connection connection) {
        return new StoredConnection(
                connection.getWorkspaceId(),
                connection.fencingToken(),
                connection.getConfig(),
                connection.hasCredentials(),
                connection.getActivatedAt());
    }

    public List<Long> findActiveWorkspaceIds(IntegrationKind kind) {
        return connections.findWorkspaceIdsByKindAndState(kind, ConnectionState.ACTIVE);
    }

    /**
     * All values come from one row. The credential itself is not among them: {@link CredentialReader#findBearerToken}
     * reads it while the row stays the same.
     *
     * @param activatedAt when the connection last became active; null when no record names the time
     */
    public record StoredConnection(
            long workspaceId,
            ConnectionFencingToken fencingToken,
            ConnectionConfig config,
            boolean hasCredentials,
            @Nullable Instant activatedAt) {
        public long id() {
            return fencingToken.connectionId();
        }
    }

    public record AccountWorkspace(long workspaceId, String providerAccountId) {}
}
