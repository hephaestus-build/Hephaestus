package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySources;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class RepositorySourceQuery implements RepositorySources {
    private final ActiveConnections sources;
    private final IdentityProviderLookup identityProviders;

    @Override
    public Optional<Long> providerId(long workspaceId) {
        return sources.findActive(workspaceId)
                .flatMap(source -> identityProviders.findId(source.kind().scmProviderType(), source.serverUrl()));
    }
}
