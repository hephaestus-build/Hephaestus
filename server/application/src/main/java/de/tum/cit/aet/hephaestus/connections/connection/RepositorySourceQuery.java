package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySources;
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
    public Optional<Long> providerId(long workspaceId) {
        return sources.findActive(workspaceId)
                .flatMap(source -> identityProviders.findId(source.kind().scmProviderType(), source.serverUrl()));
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
    public Capture capture(long workspaceId, long providerId) {
        var provider = registered(providerId).orElse(null);
        if (provider == null) return Missing.UNREGISTERED_PROVIDER;
        var matches = connections.repositoryAccess(workspaceId, provider.kind().name(), provider.serverUrl());
        return matches.size() == 1 ? matches.getFirst() : Missing.NO_ACTIVE_SOURCE;
    }
}
