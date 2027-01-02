package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLocks.RepositorySourceLocks;
import de.tum.cit.aet.hephaestus.context.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.ProviderMembers;
import de.tum.cit.aet.hephaestus.organizations.workspaces.ProviderSync;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class StoredConnectionLocks implements ConnectionLocks, RepositorySourceLocks {
    private final ConnectionRepository connections;
    private final WorkspaceLocks workspaces;
    private final ProviderMembers members;
    private final RepositorySourceQuery repositorySources;

    @Override
    public Optional<Long> lockServerId(long workspaceId, long connectionId) {
        return connections.lockMonitorSource(workspaceId, connectionId).flatMap(repositorySources::serverId);
    }

    @Override
    public Optional<RepositorySources.Answer> lockRepositoryAnswer(
            long workspaceId, long serverId, long connectionId, long credentialGeneration, long lifecycleGeneration) {
        return repositorySources
                .registered(serverId)
                .flatMap(provider -> connections
                        .lockRepositoryAnswer(
                                workspaceId,
                                provider.kind().name(),
                                serverId,
                                connectionId,
                                credentialGeneration,
                                lifecycleGeneration)
                        .map(access -> new RepositorySources.Answer(access, provider.publicRepositoryProvesAccess())));
    }

    @Override
    public Optional<Long> recordGroupPath(long workspaceId, ConnectionFencingToken grant, String path) {
        if (!workspaces.holdActive(workspaceId) || hold(workspaceId, grant).isEmpty()) return Optional.empty();
        Connection source = connections
                .findByIdAndWorkspaceId(grant.connectionId(), workspaceId)
                .orElseThrow();
        Long group = source.getConfig().connectedGroupId();
        if (group == null) return Optional.empty();
        source.confirmRoot(new Connection.Root(group, AccountType.ORG, path, null));
        return Optional.of(group);
    }

    @Override
    public int applyRoster(ProviderSync sync, ConnectionFencingToken grant, ProviderMembers.Update update) {
        // ProviderSync already holds the workspace. A pause still permits reductions of access.
        if (shareGrant(sync.workspaceId(), grant).isEmpty()) return 0;
        return members.apply(sync, grant.connectionId(), update);
    }

    @Override
    public Optional<LockedConnection> hold(long workspaceId, ConnectionFencingToken fencingToken) {
        shareWorkspace(workspaceId);
        return connections
                .lockGrant(
                        workspaceId,
                        fencingToken.connectionId(),
                        fencingToken.kind().name(),
                        fencingToken.lifecycleGeneration(),
                        fencingToken.credentialGeneration())
                .map(version -> new LockedConnection(fencingToken, version));
    }

    @Override
    public boolean share(long workspaceId, ConnectionFencingToken fencingToken) {
        return shareRevision(workspaceId, fencingToken).isPresent();
    }

    @Override
    public void requireShare(long workspaceId, ConnectionFencingToken fencingToken) {
        if (!share(workspaceId, fencingToken)) throw new ConnectionEndedException(workspaceId);
    }

    @Override
    public Optional<Long> shareRevision(long workspaceId, ConnectionFencingToken fencingToken) {
        return workspaces.holdActive(workspaceId) ? shareGrant(workspaceId, fencingToken) : Optional.empty();
    }

    private Optional<Long> shareGrant(long workspaceId, ConnectionFencingToken fencingToken) {
        return connections.shareGrant(
                workspaceId,
                fencingToken.connectionId(),
                fencingToken.kind().name(),
                fencingToken.lifecycleGeneration(),
                fencingToken.credentialGeneration());
    }

    @Override
    public boolean tryShare(long workspaceId, ConnectionFencingToken fencingToken) {
        return workspaces.tryHold(workspaceId) == WorkspaceLocks.Hold.ACTIVE
                && connections
                        .tryShareGrant(
                                workspaceId,
                                fencingToken.connectionId(),
                                fencingToken.kind().name(),
                                fencingToken.lifecycleGeneration(),
                                fencingToken.credentialGeneration())
                        .isPresent();
    }

    @Override
    public boolean shareActive(long workspaceId, long connectionId) {
        return connections.shareActive(workspaceId, connectionId).isPresent();
    }

    @Override
    public boolean shareStored(long workspaceId, IntegrationKind kind, String providerAccountId) {
        shareWorkspace(workspaceId);
        return connections.shareStored(workspaceId, kind, providerAccountId).isPresent();
    }

    @Override
    public Optional<LockedConnection> holdActive(long workspaceId, IntegrationKind kind) {
        return lockActive(workspaceId, kind, null);
    }

    @Override
    public Optional<LockedConnection> holdActive(long workspaceId, IntegrationKind kind, long connectionId) {
        return lockActive(workspaceId, kind, connectionId);
    }

    private Optional<LockedConnection> lockActive(long workspaceId, IntegrationKind kind, @Nullable Long connectionId) {
        shareWorkspace(workspaceId);
        return ConnectionSources.unique(connections.lockActiveGrants(workspaceId, kind.name(), connectionId))
                .map(row -> new LockedConnection(
                        new ConnectionFencingToken(
                                row.getId(), kind, row.getLifecycleGeneration(), row.getCredentialsGeneration()),
                        row.getVersion()));
    }

    /**
     * Each way to end a connection locks the workspace row first, so a caller that locked only the connection could
     * deadlock with it. A suspended workspace keeps its grants, so its status decides only about new data.
     */
    private void shareWorkspace(long workspaceId) {
        var _ = workspaces.holdActive(workspaceId);
    }
}
