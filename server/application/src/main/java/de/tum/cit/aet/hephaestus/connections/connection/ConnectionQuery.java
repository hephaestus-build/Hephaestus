package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.AuthMode;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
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
                ConnectionQueries.Activity,
                SyncConnections,
                IdentityProviderLookup.WorkspaceSources {
    private final ConnectionRepository connections;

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
        return connections.findSettingsRows(workspaceId).stream()
                .filter(row -> row.kind() == kind && actsForAnInstallation(row.config()))
                .map(ConnectionRepository.SettingsRow::providerAccountId)
                .filter(Objects::nonNull)
                .toList();
    }

    private static boolean actsForAnInstallation(ConnectionConfig config) {
        return config.sourceAccess()
                .filter(access -> access.mode() == AuthMode.INSTALLATION_APP)
                .isPresent();
    }

    @Override
    @WorkspaceAgnostic("Enumerates subscribed workspaces; each subscriber check binds its workspace")
    public List<Long> findWorkspaceIdsByKindAndState(IntegrationKind kind, ConnectionState state) {
        return connections.findWorkspaceIdsByKindAndState(kind, state);
    }

    @Override
    public List<ConnectionView> findAwaitingErasure(long workspaceId, IntegrationKind kind) {
        return connections.findViewsAwaitingErasure(workspaceId, kind);
    }

    @Override
    public Optional<Instant> findErasureDate(long workspaceId, long connectionId) {
        return connections.findSummaryRows(workspaceId).stream()
                .filter(row -> row.id() == connectionId)
                .findFirst()
                .flatMap(row -> Optional.ofNullable(row.eraseAfter()));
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
    public Optional<ConnectionProblem> findProblem(long workspaceId, long connectionId) {
        return connections.findSummaryRows(workspaceId).stream()
                .filter(row -> row.id() == connectionId)
                .findFirst()
                .map(ConnectionRepository.SummaryRow::problem);
    }

    @Override
    public Optional<Long> findActiveId(long workspaceId, IntegrationKind kind) {
        return findActive(workspaceId, kind).map(ConnectionView::id);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean holdForActivity(long workspaceId, long connectionId) {
        return connections.holdActiveForActivity(workspaceId, connectionId).isPresent();
    }

    @Override
    public Optional<ConnectionView> findActive(long workspaceId, IntegrationKind kind) {
        return connections.findViewsInState(workspaceId, kind, ConnectionState.ACTIVE, Limit.of(1)).stream()
                .findFirst();
    }

    @Override
    public Optional<ConnectionView> findReferenced(WorkspaceConnectionRef ref) {
        return connections.findView(ref.workspaceId(), ref.kind(), ref.connectionId());
    }

    @Override
    public Optional<ConnectionView> findByProviderAccountId(
            long workspaceId, IntegrationKind kind, String providerAccountId) {
        return connections.findViewByProviderAccountId(workspaceId, kind, providerAccountId);
    }
}
