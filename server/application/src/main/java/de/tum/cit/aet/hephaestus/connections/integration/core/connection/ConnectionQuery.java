package de.tum.cit.aet.hephaestus.connections.integration.core.connection;

import de.tum.cit.aet.hephaestus.connections.integration.core.spi.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.integration.core.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.core.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.core.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationRef;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationState;
import java.util.List;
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
                IdentityProviderLookup.WorkspaceSources {
    private final ConnectionRepository connections;
    private final ConnectionAuditRepository audit;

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
                .anyMatch(connection -> PersonSourceNamespace.from(
                                kind.name(), SourceProviderNamespaces.configuredUrl(connection.config()))
                        .flatMap(namespace -> ScmOrigin.of(namespace.serverUrl()))
                        .equals(Optional.of(origin)));
    }

    @Override
    public List<ConnectionView> findByWorkspaceId(long workspaceId) {
        return connections.findViewsByWorkspaceId(workspaceId);
    }

    @Override
    public List<ConnectionSetup> findSetups(long workspaceId) {
        return connections.findByWorkspaceId(workspaceId).stream()
                .map(connection -> {
                    boolean app = connection.getConfig() instanceof ConnectionConfig.GitHubAppConfig;
                    return new ConnectionSetup(connection.getId(), app, !app && connection.hasCredentials());
                })
                .toList();
    }

    @Override
    @WorkspaceAgnostic("Enumerates subscribed workspaces; each subscriber check binds its workspace")
    public List<Long> findWorkspaceIdsByKindAndState(IntegrationKind kind, IntegrationState state) {
        return connections.findWorkspaceIdsByKindAndState(kind, state);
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
}
