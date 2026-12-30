package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.contract.Connection;
import de.tum.cit.aet.hephaestus.connections.contract.Connection.Grant;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySources;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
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
    public Optional<Long> providerId(long workspaceId) {
        return sources.findActive(workspaceId)
                .flatMap(source -> identityProviders.findId(source.kind().scmProviderType(), source.serverUrl()));
    }

    @Override
    public Optional<Long> providerId(long workspaceId, String tool) {
        return catalog.sourceKinds().stream()
                .filter(kind -> kind.path().equals(tool))
                .findFirst()
                .flatMap(kind -> sources.findActive(workspaceId, kind))
                .flatMap(source -> identityProviders.findId(source.kind().scmProviderType(), source.serverUrl()));
    }

    @Override
    public Map<Long, Long> providerIds(long workspaceId) {
        var byType = sources.activeSources(workspaceId).stream()
                .collect(Collectors.groupingBy(source -> source.kind().scmProviderType()));
        var ids = new HashMap<Long, Long>();
        byType.forEach((type, active) -> {
            var origins = active.stream()
                    .flatMap(source -> type.sourceOrigin(source.serverUrl()).stream())
                    .collect(Collectors.toSet());
            var byUrl = identityProviders.atOrigins(type, origins).stream()
                    .collect(Collectors.toMap(
                            IdentityProviderLookup.Provider::serverUrl, IdentityProviderLookup.Provider::id));
            for (var source : active) {
                Long id = byUrl.get(source.serverUrl());
                if (id != null) ids.put(source.connectionId(), id);
            }
        });
        return Map.copyOf(ids);
    }

    Optional<Long> providerId(ConnectionRepository.MonitorSource source) {
        return catalog.sourceKinds().stream()
                .filter(kind -> catalog.connectableKinds().contains(kind))
                .filter(kind -> kind.name().equals(source.kind()) && kind.providerType() != null)
                .findFirst()
                .flatMap(kind -> identityProviders.findId(kind.scmProviderType(), source.serverUrl()));
    }

    record Registration(IntegrationKind kind, String serverUrl, boolean publicRepositoryProvesAccess) {}

    Optional<Registration> registered(long providerId) {
        return identityProviders
                .findById(providerId)
                .flatMap(provider -> catalog.sourceKinds().stream()
                        .filter(kind -> catalog.connectableKinds().contains(kind))
                        .filter(kind -> kind.providerType() == provider.type())
                        .map(kind -> new Registration(
                                kind, provider.serverUrl(), catalog.publicRepositoryProvesAccess(kind)))
                        .findFirst());
    }

    @Override
    @Transactional(readOnly = true)
    public Capture capture(long workspaceId, long providerId, long connectionId) {
        var provider = registered(providerId).orElse(null);
        if (provider == null) return Missing.UNREGISTERED_PROVIDER;
        return connections
                .repositoryAccess(workspaceId, provider.kind().name(), provider.serverUrl(), connectionId)
                .<Capture>map(access -> access)
                .orElse(Missing.NO_ACTIVE_SOURCE);
    }

    @Override
    @Transactional(readOnly = true)
    public Capture capture(long workspaceId, long providerId) {
        var provider = registered(providerId).orElse(null);
        if (provider == null) return Missing.UNREGISTERED_PROVIDER;
        var matches = connections.repositoryAccess(workspaceId, provider.kind().name(), provider.serverUrl());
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
