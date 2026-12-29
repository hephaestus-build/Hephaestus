package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.ProviderMembers;
import de.tum.cit.aet.hephaestus.workspaces.ProviderSync;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class StoredConnectionLocks implements ConnectionLocks {
    private final ConnectionRepository connections;
    private final WorkspaceLocks workspaces;
    private final ProviderMembers members;

    @Override
    public boolean renameInstallation(
            long workspaceId, ConnectionFencingToken grant, long accountId, @Nullable String before, String path) {
        if (hold(workspaceId, grant).isEmpty()) return false;
        Connection source = connections
                .findByIdAndWorkspaceId(grant.connectionId(), workspaceId)
                .orElseThrow();
        Connection.Root root = source.getRoot();
        if (root == null) return true;
        if (root.nativeId() != accountId || (before != null && !before.equalsIgnoreCase(root.path()))) return false;
        source.confirmRoot(new Connection.Root(root.nativeId(), root.type(), path, null));
        return true;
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
        if (!shareGrant(sync.workspaceId(), grant)) return 0;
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
        return workspaces.holdActive(workspaceId) && shareGrant(workspaceId, fencingToken);
    }

    private boolean shareGrant(long workspaceId, ConnectionFencingToken fencingToken) {
        return connections
                .shareGrant(
                        workspaceId,
                        fencingToken.connectionId(),
                        fencingToken.kind().name(),
                        fencingToken.lifecycleGeneration(),
                        fencingToken.credentialGeneration())
                .isPresent();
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
        shareWorkspace(workspaceId);
        return connections
                .lockActiveGrant(workspaceId, kind.name())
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
