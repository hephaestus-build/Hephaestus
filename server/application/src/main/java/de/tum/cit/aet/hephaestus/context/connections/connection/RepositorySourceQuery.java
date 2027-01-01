package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.contract.Connection;
import de.tum.cit.aet.hephaestus.context.connections.contract.Connection.Grant;
import de.tum.cit.aet.hephaestus.context.connections.contract.RepositorySources;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
class RepositorySourceQuery implements RepositorySources {
    private final ActiveConnections sources;
    private final IdentityProviderLookup identityProviders;
    private final ConnectionRepository connections;
    private final IntegrationCatalog catalog;

    @Override
    public Optional<Long> serverId(long workspaceId) {
        return sources.findActive(workspaceId).map(ActiveConnection::serverId);
    }

    @Override
    public Optional<Long> serverId(long workspaceId, String tool) {
        return catalog.sourceKinds().stream()
                .filter(kind -> kind.path().equals(tool))
                .findFirst()
                .flatMap(kind -> sources.findActive(workspaceId, kind))
                .map(ActiveConnection::serverId);
    }

    @Override
    public Map<Long, Long> serverIds(long workspaceId) {
        var ids = new HashMap<Long, Long>();
        for (var source : sources.activeSources(workspaceId)) {
            var id = source.serverId();
            if (id != null) ids.put(source.connectionId(), id);
        }
        return Map.copyOf(ids);
    }

    Optional<Long> serverId(ConnectionRepository.MonitorSource source) {
        return catalog.sourceKinds().stream()
                .filter(kind -> catalog.connectableKinds().contains(kind))
                .filter(kind -> kind.name().equals(source.kind()) && kind.providerType() != null)
                .findFirst()
                .map(kind -> source.serverId());
    }

    record Registration(IntegrationKind kind, boolean publicRepositoryProvesAccess) {}

    Optional<Registration> registered(long serverId) {
        return identityProviders
                .findById(serverId)
                .flatMap(provider -> catalog.sourceKinds().stream()
                        .filter(kind -> catalog.connectableKinds().contains(kind))
                        .filter(kind -> kind.providerType() == provider.type())
                        .map(kind -> new Registration(kind, catalog.publicRepositoryProvesAccess(kind)))
                        .findFirst());
    }

    @Override
    @Transactional(readOnly = true)
    public Capture capture(long workspaceId, long serverId, long connectionId) {
        var provider = registered(serverId).orElse(null);
        if (provider == null) return Missing.UNREGISTERED_PROVIDER;
        return connections
                .repositoryAccess(workspaceId, provider.kind().name(), serverId, connectionId)
                .<Capture>map(access -> access)
                .orElse(Missing.NO_ACTIVE_SOURCE);
    }

    @Override
    @Transactional(readOnly = true)
    public Capture capture(long workspaceId, long serverId) {
        var provider = registered(serverId).orElse(null);
        if (provider == null) return Missing.UNREGISTERED_PROVIDER;
        var matches = connections.repositoryAccess(workspaceId, provider.kind().name(), serverId);
        return matches.size() == 1 ? matches.getFirst() : Missing.NO_ACTIVE_SOURCE;
    }

    @Override
    public Optional<Grant> renewed(Grant start) {
        return requestGrant(start.connection().workspaceId(), start.connection().connectionId())
                .filter(next -> next.connection().equals(start.connection())
                        && next.lifecycleGeneration() == start.lifecycleGeneration()
                        && next.credentialGeneration() > start.credentialGeneration());
    }

    @Override
    public Optional<Grant> requestGrant(long workspaceId) {
        return sources.findForRequests(workspaceId).map(source -> grant(workspaceId, source));
    }

    @Override
    public Optional<Grant> requestGrant(long workspaceId, long connectionId) {
        return sources.findForRequests(workspaceId, connectionId).map(source -> grant(workspaceId, source));
    }

    private static Grant grant(long workspaceId, ActiveConnection source) {
        var fence = source.fencingToken();
        var connection =
                new Connection(workspaceId, source.connectionId(), source.kind().path(), source.providerAccountId());
        return new Grant(connection, fence.lifecycleGeneration(), fence.credentialGeneration());
    }
}
