package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.AuthMode;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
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
                ConnectionQueries.Removed,
                SyncConnections,
                IdentityProviderLookup.WorkspaceSources {
    private final ConnectionRepository connections;
    private final WorkspaceSummaryQuery workspaces;

    @Override
    public boolean hasActiveSourceInstance(long workspaceId, IdentityProviderType type, String origin) {
        var kind = IntegrationKind.of(type);
        if (kind == null) return false;
        return connections.findStored(workspaceId, kind, ConnectionState.ACTIVE).stream()
                .anyMatch(connection -> connection.config().sourceOrigin(kind).equals(Optional.of(origin)));
    }

    @Override
    public List<ConnectionView> findByWorkspaceId(long workspaceId) {
        return connections.findViewsByWorkspaceId(workspaceId);
    }

    @Override
    public List<String> findAppInstallationKeys(long workspaceId, IntegrationKind kind) {
        return connections.findSettingsRows(workspaceId, List.of(kind)).stream()
                .filter(row -> actsForAnInstallation(row.config()))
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
    public boolean isCurrent(ConnectionLifecycleEvent.Deactivated event) {
        return connections.existsByIdAndWorkspaceIdAndStateAndLifecycleGeneration(
                event.connectionId(), event.workspaceId(), ConnectionState.DISCONNECTED, event.generation());
    }

    @Override
    public Optional<Instant> findErasureDate(long workspaceId, long connectionId) {
        return connections.findSummaryRow(workspaceId, connectionId).map(ConnectionRepository.SummaryRow::eraseAfter);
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
    public boolean hasProblem(long workspaceId, long connectionId) {
        return connections
                .findSummaryRow(workspaceId, connectionId)
                .filter(row -> row.problem() != null)
                .isPresent();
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
    public List<WorkspaceConnectionRef> findActiveRefs(long workspaceId, IntegrationKind kind) {
        boolean usable = workspaces
                        .findState(workspaceId)
                        .filter(WorkspaceSummaryQuery.WorkspaceState::active)
                        .isPresent()
                && connections.findCredentialRefusedSince(workspaceId, kind).isEmpty();
        if (!usable) return List.of();
        return findActive(workspaceId, kind).stream()
                .map(active -> new WorkspaceConnectionRef(kind, workspaceId, active.providerAccountId(), active.id()))
                .toList();
    }

    @Override
    public Optional<Instant> activeSince(long workspaceId, IntegrationKind kind) {
        return connections.findActive(workspaceId, kind).map(Connection::getActivatedAt);
    }

    @Override
    public Optional<Instant> removedAt(long workspaceId, IntegrationKind kind) {
        return connections
                .findCredentialRefusedSince(workspaceId, kind)
                .or(() -> Optional.ofNullable(connections.findRemovedAt(workspaceId, kind)));
    }

    @Override
    public List<Long> findRemovedWorkspaceIds(IntegrationKind kind) {
        return connections.findWorkspaceIdsAwaitingErasure(kind);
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
