package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.events.IntegrationAttentionChangedEvent;
import de.tum.cit.aet.hephaestus.connections.spi.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.spi.SyncConnections;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ConnectionQuery
        implements ConnectionQueries,
                ConnectionQueries.SourceRemoval,
                ConnectionQueries.Activity,
                ConnectionQueries.ActiveSources,
                SyncConnections,
                IdentityProviderLookup.WorkspaceSources {
    private final ConnectionRepository connections;
    private final ConnectionAuditRepository audit;
    private final ActiveScmConnections activeScm;

    @Override
    @WorkspaceAgnostic("Heals Outline webhook routes across workspaces; each registration binds its workspace")
    public List<WebhookRoute> findActiveOutlineRoutes() {
        return connections.findActiveOutlineRoutes().stream()
                .map(row -> new WebhookRoute(row.getWorkspaceId(), row.getRoute()))
                .toList();
    }

    @Override
    public boolean hasActiveSourceInstance(long workspaceId, IntegrationKind kind, String origin) {
        return connections.findActiveWorkspaceConfigs(List.of(workspaceId)).stream()
                .filter(connection -> connection.kind() == kind)
                .anyMatch(connection -> connection.config().sourceOrigin(kind).equals(Optional.of(origin)));
    }

    @Override
    public List<ConnectionView> findByWorkspaceId(long workspaceId) {
        return connections.findViewsByWorkspaceId(workspaceId);
    }

    @Override
    public List<String> findAppInstallationKeys(long workspaceId, IntegrationKind kind) {
        return connections.findViewsByWorkspaceId(workspaceId).stream()
                .filter(row -> row.kind() == kind && row.config() instanceof ConnectionConfig.GitHubAppConfig)
                .map(ConnectionView::instanceKey)
                .filter(Objects::nonNull)
                .toList();
    }

    @Override
    @WorkspaceAgnostic("Compares the installations of all workspaces with GitHub; reads no workspace content")
    public List<ConnectedInstallation> findConnectedInstallations() {
        return connections
                .findAllByKindAndStateIn(
                        IntegrationKind.GITHUB, List.of(IntegrationState.ACTIVE, IntegrationState.SUSPENDED))
                .stream()
                .map(Connection::getConfig)
                .filter(ConnectionConfig.GitHubAppConfig.class::isInstance)
                .map(ConnectionConfig.GitHubAppConfig.class::cast)
                .filter(app -> app.installationId() != null)
                .map(app -> new ConnectedInstallation(Objects.requireNonNull(app.installationId()), app.appId()))
                .toList();
    }

    @Override
    @WorkspaceAgnostic("Enumerates subscribed workspaces; each subscriber check binds its workspace")
    public List<Long> findWorkspaceIdsByKindAndState(IntegrationKind kind, IntegrationState state) {
        return connections.findWorkspaceIdsByKindAndState(kind, state);
    }

    @Override
    public Optional<Source> findForSync(long workspaceId, long connectionId) {
        return connections.findSyncSource(workspaceId, connectionId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Source> holdForSync(long workspaceId, long connectionId) {
        // A managed entity can predate the wait for the lock. Read the columns again once we hold it.
        return connections
                .findAndLockLifecycleConnection(connectionId, workspaceId)
                .flatMap(id -> connections.findSyncSource(workspaceId, id));
    }

    @Override
    public Optional<Long> findActiveId(long workspaceId, IntegrationKind kind) {
        return findActive(workspaceId, kind).map(ConnectionSnapshot::id);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean holdForActivity(long workspaceId, long connectionId) {
        return connections.holdActiveForActivity(workspaceId, connectionId).isPresent();
    }

    @Override
    public Optional<ConnectionSnapshot> findActive(long workspaceId, IntegrationKind kind) {
        return connections.findViewsInState(workspaceId, kind, IntegrationState.ACTIVE, Limit.of(1)).stream()
                .findFirst();
    }

    @Override
    public Optional<ConnectionConfig> findActiveOrSuspendedConfig(long workspaceId, IntegrationKind kind) {
        return findActive(workspaceId, kind)
                .or(() ->
                        connections
                                .findViewsInState(workspaceId, kind, IntegrationState.SUSPENDED, Limit.of(1))
                                .stream()
                                .findFirst())
                .map(ConnectionSnapshot::config);
    }

    @Override
    public boolean hasConnectionInState(long workspaceId, IntegrationKind kind, IntegrationState state) {
        return !connections
                .findViewsInState(workspaceId, kind, state, Limit.of(1))
                .isEmpty();
    }

    @Override
    public boolean endsWorkspaceSource(IntegrationRef ref, String eventType, String correlationId) {
        var connection = referenced(ref).orElse(null);
        if (connection == null || connection.state() == IntegrationState.PENDING) return false;
        boolean readsThroughAnother = connections
                .findByWorkspaceIdAndStateAndKindIn(
                        ref.workspaceId(), IntegrationState.ACTIVE, ActiveScmConnections.SCM_KINDS)
                .stream()
                .anyMatch(active -> active.getId() != connection.id());
        if (readsThroughAnother) return false;
        return connection.state() != IntegrationState.UNINSTALLED
                || audit.canResumeSourceRemoval(
                        connection.id(), ref.workspaceId(), eventType, correlationId, ActiveScmConnections.SCM_KINDS);
    }

    @Override
    public Optional<ConnectionView> findReferenced(IntegrationRef ref) {
        return referenced(ref);
    }

    private Optional<ConnectionView> referenced(IntegrationRef ref) {
        return connections
                .findReferencedViews(ref.workspaceId(), ref.kind(), ref.connectionId(), ref.instanceKey(), Limit.of(1))
                .stream()
                .findFirst();
    }

    @Override
    public Optional<IntegrationKind> findActiveProviderKind(long workspaceId) {
        return activeScm.kind(workspaceId);
    }

    @Override
    public boolean isProviderSuspended(long workspaceId, IntegrationKind kind) {
        return connections
                .findActive(workspaceId, kind)
                .filter(connection ->
                        connection.getAttentionProblem() == IntegrationAttentionChangedEvent.Problem.PROVIDER_SUSPENDED)
                .isPresent();
    }

    @Override
    public Optional<ActiveSource> findActiveSource(long workspaceId, IntegrationKind kind) {
        return referenced(new IntegrationRef(kind, workspaceId, null))
                .map(row -> new ActiveSource(
                        row.id(), row.instanceKey(), row.config().sourceOrigin(kind)));
    }
}
