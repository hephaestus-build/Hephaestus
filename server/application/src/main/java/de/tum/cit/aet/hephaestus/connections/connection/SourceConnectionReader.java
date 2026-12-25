package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository.SourceConnectionRow;
import de.tum.cit.aet.hephaestus.connections.connection.SourceConnection.Health;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig.SourceAccess;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.platform.security.MissingCredentialKeyException;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery.WorkspaceState;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Turns the stored row of a source-control connection into the one record that the rest of the server reads. For that
 * record it reads columns and no entity, so a caller that waited for the row sees what was committed meanwhile.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
class SourceConnectionReader implements SourceConnections {
    /** A workspace has at most one active connection of these kinds: {@code uq_connection_one_active_github_or_gitlab_per_workspace}. */
    static final List<IntegrationKind> SOURCE_KINDS = Stream.of(IntegrationKind.values())
            .filter(kind -> kind.family() == IntegrationFamily.SCM)
            .toList();

    static final String TWO_ACTIVE =
            "This workspace has two active source-control connections, which Hephaestus does not support. Ask your instance operator to fix it.";

    private final ConnectionRepository connections;
    private final CredentialReader credentials;
    private final WorkspaceSummaryQuery workspaces;

    @Override
    public Optional<SourceConnection> findActive(long workspaceId) {
        return onlyActive(sources(connections.findActiveOrNamed(workspaceId, null)))
                .flatMap(SourceConnectionReader::toSource);
    }

    @Override
    public Optional<SourceConnection> findForRequests(long workspaceId) {
        return findActive(workspaceId).filter(source -> mayAsk(workspaces, workspaceId));
    }

    /** Ask this after the read of the connection, so that a workspace that stops between the two reads is refused. */
    static boolean mayAsk(WorkspaceSummaryQuery workspaces, long workspaceId) {
        return workspaces.findState(workspaceId).filter(WorkspaceState::active).isPresent();
    }

    /** An unreadable token leaves the caller's transaction usable, so a read of every workspace can skip this one. */
    @Override
    @Transactional(
            readOnly = true,
            noRollbackFor = {CredentialUnreadableException.class, MissingCredentialKeyException.class})
    public boolean hasToken(long workspaceId, IntegrationKind kind) {
        return connections
                .findActive(workspaceId, kind)
                .flatMap(credentials::credentialsOf)
                .filter(stored ->
                        stored instanceof BearerToken bearer && !bearer.token().isBlank())
                .isPresent();
    }

    @Override
    public Optional<SourceConnection> find(long workspaceId, long connectionId) {
        return sources(connections.findActiveOrNamed(workspaceId, connectionId)).stream()
                .findFirst()
                .flatMap(SourceConnectionReader::toSource);
    }

    @Override
    public List<SourceConnection> findAll(long workspaceId) {
        return connections.findSourceConnectionsInAnyState(workspaceId, SOURCE_KINDS).stream()
                .flatMap(row -> toSource(row).stream())
                .toList();
    }

    /** Two active source connections are corrupt data. No read may choose one of them. */
    static <T> Optional<T> onlyActive(List<T> active) {
        if (active.size() > 1) {
            throw new IllegalStateException(TWO_ACTIVE);
        }
        return active.stream().findFirst();
    }

    static Optional<SourceConnection> toSource(Connection connection) {
        return toSource(new SourceConnectionRow(
                connection.getId(),
                connection.getKind(),
                connection.getState(),
                connection.getLifecycleGeneration(),
                connection.getCredentialsGeneration(),
                connection.getVersion(),
                connection.getConfig(),
                connection.getProviderAccountId(),
                connection.getProblems()));
    }

    private static List<SourceConnectionRow> sources(List<SourceConnectionRow> rows) {
        return rows.stream().filter(row -> SOURCE_KINDS.contains(row.kind())).toList();
    }

    private static Optional<SourceConnection> toSource(SourceConnectionRow row) {
        return access(row.kind(), row.config()).map(access -> source(row, access));
    }

    /** Empty for a row whose settings belong to another provider: it grants no source. */
    static Optional<SourceAccess> access(IntegrationKind kind, ConnectionConfig config) {
        return config.kind() == kind ? config.sourceAccess() : Optional.empty();
    }

    private static SourceConnection source(SourceConnectionRow row, SourceAccess access) {
        return new SourceConnection(
                new ConnectionFencingToken(
                        row.id(), row.kind(), row.lifecycleGeneration(), row.credentialsGeneration()),
                row.state(),
                row.version(),
                access.mode(),
                access.serverUrl(),
                ScmOrigin.of(access.serverUrl()).orElse(null),
                access.installationId(),
                row.config().connectedGroupId(),
                row.providerAccountId(),
                new Health(
                        row.reported().containsKey(ConnectionProblemType.CREDENTIAL_REFUSED),
                        row.reported().containsKey(ConnectionProblemType.PROVIDER_SUSPENDED)));
    }
}
