package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection.GroupFacts;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection.InstallationFacts;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection.ToolFacts;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository.SourceConnectionRow;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig.SourceAccess;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.platform.security.MissingCredentialKeyException;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery.WorkspaceState;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Turns the stored rows of source-control connections into the records that the rest of the server reads. For them it
 * reads columns and no entity, so a caller that waited for the row sees what was committed meanwhile.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
class SourceConnectionReader implements ActiveConnections, RecordedConnections {
    /** A workspace has at most one active connection of these kinds: {@code uq_connection_one_active_github_or_gitlab_per_workspace}. */
    static final List<IntegrationKind> SOURCE_KINDS = Stream.of(IntegrationKind.values())
            .filter(kind -> kind.family() == IntegrationFamily.SCM)
            .toList();

    static final String TWO_ACTIVE =
            "This workspace has two active source-control connections, which Hephaestus does not support. Ask your instance operator to fix it.";

    private final ConnectionRepository connections;
    private final CredentialReader credentials;
    private final WorkspaceSummaryQuery workspaces;
    private final ConnectionWebhooks webhooks;

    @Override
    public Optional<ActiveConnection> findActive(long workspaceId) {
        return onlyActive(sources(connections.findActiveOrNamed(workspaceId, null)))
                .flatMap(row -> access(row.kind(), row.config()).map(access -> active(row, access)));
    }

    @Override
    public Optional<ActiveConnection> findForRequests(long workspaceId) {
        return findActive(workspaceId)
                .filter(source -> !source.has(ConnectionProblemType.PROVIDER_SUSPENDED))
                .filter(source -> mayAsk(workspaces, workspaceId));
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
    public Optional<Long> findActiveId(long workspaceId, IntegrationKind kind) {
        return connections.findActiveId(workspaceId, kind);
    }

    @Override
    public boolean hasWebhook(long workspaceId, long connectionId) {
        return webhooks.hasWebhook(workspaceId, connectionId);
    }

    @Override
    public Optional<RecordedConnection> find(long workspaceId, long connectionId) {
        return sources(connections.findActiveOrNamed(workspaceId, connectionId)).stream()
                .findFirst()
                .flatMap(SourceConnectionReader::recorded);
    }

    @Override
    public List<RecordedConnection> findAll(long workspaceId) {
        return connections.findSourceConnectionsInAnyState(workspaceId, SOURCE_KINDS).stream()
                .flatMap(row -> recorded(row).stream())
                .toList();
    }

    @Override
    public Optional<RecordedConnection> findLastActive(long workspaceId) {
        var all = findAll(workspaceId);
        return onlyActive(all.stream()
                        .filter(connection -> connection.state() == ConnectionState.ACTIVE)
                        .toList())
                .or(() -> all.stream().findFirst());
    }

    @Override
    public Optional<Long> findInstallationWorkspaceId(long installationId) {
        return connections.findInstallationWorkspaceId(installationId);
    }

    /** Two active source connections are corrupt data. No read may choose one of them. */
    static <T> Optional<T> onlyActive(List<T> active) {
        if (active.size() > 1) {
            throw new IllegalStateException(TWO_ACTIVE);
        }
        return active.stream().findFirst();
    }

    private static List<SourceConnectionRow> sources(List<SourceConnectionRow> rows) {
        return rows.stream().filter(row -> SOURCE_KINDS.contains(row.kind())).toList();
    }

    /** Empty for a row whose settings belong to another provider: it grants no source. */
    static Optional<SourceAccess> access(IntegrationKind kind, ConnectionConfig config) {
        return config.kind() == kind ? config.sourceAccess() : Optional.empty();
    }

    private static ActiveConnection active(SourceConnectionRow row, SourceAccess access) {
        var problems = ConnectionProblems.of(new ConnectionProblems.Facts(
                row.state(), row.config().credentialUse(), row.rotationFailedAt(), row.reported()));
        return new ActiveConnection(
                new ConnectionFencingToken(
                        row.id(), row.kind(), row.lifecycleGeneration(), row.credentialsGeneration()),
                row.version(),
                access.mode(),
                access.serverUrl(),
                row.providerAccountId(),
                row.activatedAt(),
                problems.stream().map(ConnectionProblem::type).collect(Collectors.toUnmodifiableSet()),
                facts(row.config(), access));
    }

    private static @Nullable ToolFacts facts(ConnectionConfig config, SourceAccess access) {
        Long groupId = config.connectedGroupId();
        if (groupId != null) return new GroupFacts(groupId);
        Long installationId = access.installationId();
        return installationId == null ? null : new InstallationFacts(installationId);
    }

    private static Optional<RecordedConnection> recorded(SourceConnectionRow row) {
        return access(row.kind(), row.config())
                .map(access -> new RecordedConnection(
                        row.id(), row.kind(), row.state(), access.mode(), access.serverUrl(), row.providerAccountId()));
    }
}
