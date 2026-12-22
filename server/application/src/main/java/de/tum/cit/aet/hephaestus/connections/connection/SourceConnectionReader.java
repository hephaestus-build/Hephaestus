package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.SourceConnection;
import de.tum.cit.aet.hephaestus.connections.SourceConnection.Health;
import de.tum.cit.aet.hephaestus.connections.SourceConnections;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig.SourceAccess;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository.SourceConnectionRow;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Turns the stored row of a source-control connection into the one record that the rest of the server reads. It reads
 * columns and no entity, so a caller that waited for the row sees what was committed meanwhile.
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

    @Override
    public Optional<SourceConnection> findActive(long workspaceId) {
        return onlyActive(connections.findSourceConnections(workspaceId, null, SOURCE_KINDS))
                .flatMap(SourceConnectionReader::toSource);
    }

    @Override
    public Optional<SourceConnection> find(long workspaceId, long connectionId) {
        return connections.findSourceConnections(workspaceId, connectionId, SOURCE_KINDS).stream()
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

    /** Empty for a row whose settings belong to another provider: it grants no source. */
    private static Optional<SourceConnection> toSource(SourceConnectionRow row) {
        if (row.config().kind() != row.kind()) return Optional.empty();
        return row.config().sourceAccess().map(access -> source(row, access));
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
