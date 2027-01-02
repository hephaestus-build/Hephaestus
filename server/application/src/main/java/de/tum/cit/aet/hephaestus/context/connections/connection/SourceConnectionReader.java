package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection.GroupFacts;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection.InstallationFacts;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection.ToolFacts;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.ConnectionStatus;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository.SourcePath;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionSources.SourceConnectionRow;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig.SourceAccess;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceFacts;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.security.MissingCredentialKeyException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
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
class SourceConnectionReader implements ActiveConnections, RecordedConnections, ConnectionStatus {
    private final ConnectionRepository connections;
    private final ConnectionsOfOrganization organization;
    private final IntegrationCatalog tools;
    private final CredentialReader credentials;
    private final Workspaces workspaces;
    private final ConnectionWebhooks webhooks;

    @Override
    public List<ActiveConnection> activeSources(long workspaceId) {
        return sources(connections.findActiveOrNamed(workspaceId, null)).stream()
                .flatMap(row -> access(row.kind(), row.config()).map(access -> active(row, access)).stream())
                .toList();
    }

    @Override
    public Map<Long, String> activeSourcePaths() {
        return organization
                .collect(workspace -> connections.findActiveSourcePaths(workspace, tools.sourceKinds()))
                .stream()
                .collect(Collectors.toUnmodifiableMap(SourcePath::connectionId, SourcePath::path));
    }

    @Override
    public Optional<ActiveConnection> findActive(long workspaceId) {
        return ConnectionSources.unique(activeSources(workspaceId));
    }

    @Override
    public Optional<ActiveConnection> findActive(long workspaceId, IntegrationKind kind) {
        return ConnectionSources.unique(activeSources(workspaceId).stream()
                .filter(source -> source.kind().equals(kind))
                .toList());
    }

    @Override
    public Optional<ActiveConnection> findActive(long workspaceId, long connectionId) {
        return ConnectionSources.unique(sources(connections.findActiveOrNamed(workspaceId, connectionId)))
                .filter(row -> row.state() == ConnectionState.ACTIVE)
                .flatMap(row -> access(row.kind(), row.config()).map(access -> active(row, access)));
    }

    @Override
    public Optional<ActiveConnection> findForRequests(long workspaceId) {
        return forRequests(workspaceId, findActive(workspaceId));
    }

    @Override
    public Optional<ActiveConnection> findForRequests(long workspaceId, long connectionId) {
        return forRequests(workspaceId, findActive(workspaceId, connectionId));
    }

    private Optional<ActiveConnection> forRequests(long workspaceId, Optional<ActiveConnection> active) {
        return active.filter(source -> !source.paused()).filter(source -> mayAsk(workspaces, workspaceId));
    }

    /** Ask this after the read of the connection, so that a workspace that stops between the two reads is refused. */
    static boolean mayAsk(Workspaces workspaces, long workspaceId) {
        return workspaces.find(workspaceId).filter(WorkspaceFacts::active).isPresent();
    }

    /** An unreadable token leaves the caller's transaction usable, so a read of every workspace can skip this one. */
    @Override
    @Transactional(
            readOnly = true,
            noRollbackFor = {CredentialUnreadableException.class, MissingCredentialKeyException.class})
    public boolean hasToken(long workspaceId, IntegrationKind kind) {
        return hasToken(connections.findActive(workspaceId, kind));
    }

    @Override
    @Transactional(
            readOnly = true,
            noRollbackFor = {CredentialUnreadableException.class, MissingCredentialKeyException.class})
    public boolean hasToken(long workspaceId, long connectionId) {
        return hasToken(connections
                .findByIdAndWorkspaceId(connectionId, workspaceId)
                .filter(connection -> connection.getState() == ConnectionState.ACTIVE));
    }

    private boolean hasToken(Optional<Connection> active) {
        return active.filter(connection ->
                        connection.getKind().equals(connection.getConfig().kind()))
                .flatMap(credentials::credentialsOf)
                .filter(stored ->
                        stored instanceof BearerToken bearer && !bearer.token().isBlank())
                .isPresent();
    }

    @Override
    public boolean hasActive(long workspaceId, IntegrationKind kind) {
        return connections.hasActive(workspaceId, kind);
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
        return connections.findSourceConnectionsInAnyState(workspaceId, tools.sourceKinds()).stream()
                .flatMap(row -> recorded(row).stream())
                .toList();
    }

    @Override
    public Optional<RecordedConnection> findLastActive(long workspaceId) {
        var all = findAll(workspaceId);
        var active = all.stream()
                .filter(connection -> connection.state() == ConnectionState.ACTIVE)
                .toList();
        return active.isEmpty() ? all.stream().findFirst() : ConnectionSources.unique(active);
    }

    private List<SourceConnectionRow> sources(List<SourceConnectionRow> rows) {
        return rows.stream()
                .filter(row -> tools.sourceKinds().contains(row.kind()))
                .toList();
    }

    /** Empty for a row whose settings belong to another provider: it grants no source. */
    static Optional<SourceAccess> access(IntegrationKind kind, ConnectionConfig config) {
        return config.kind().equals(kind) ? config.sourceAccess() : Optional.empty();
    }

    private static ActiveConnection active(SourceConnectionRow row, SourceAccess access) {
        var problems = ConnectionProblems.of(new ConnectionProblems.Facts(
                row.state(), row.config().credentialUse(), row.rotationFailedAt(), row.reported()));
        return new ActiveConnection(
                new ConnectionFencingToken(
                        row.id(), row.kind(), row.lifecycleGeneration(), row.credentialsGeneration()),
                row.version(),
                access.mode(),
                access.server(),
                row.providerAccountId(),
                row.root() == null ? null : row.root().nativeId(),
                row.root() == null ? null : row.root().path(),
                row.activatedAt(),
                problems.stream().map(ConnectionProblem::type).collect(Collectors.toUnmodifiableSet()),
                row.pausedAt() != null,
                facts(row.config(), access),
                row.serverId(),
                row.setsRoles());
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
                        row.id(), row.kind(), row.state(), access.mode(), access.server(), row.providerAccountId()));
    }
}
