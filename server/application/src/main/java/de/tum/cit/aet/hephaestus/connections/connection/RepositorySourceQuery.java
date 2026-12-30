package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.connections.contract.Connection;
import de.tum.cit.aet.hephaestus.connections.contract.Connection.Grant;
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

    @Override
    public Optional<Grant> renewed(Grant start) {
        return requestGrant(start.connection().workspaceId())
                .filter(next -> next.connection().equals(start.connection())
                        && next.lifecycleGeneration() == start.lifecycleGeneration()
                        && next.credentialGeneration() > start.credentialGeneration());
    }

    @Override
    public Optional<Grant> requestGrant(long workspaceId) {
        return sources.findForRequests(workspaceId).map(source -> {
            var fence = source.fencingToken();
            var connection = new Connection(
                    workspaceId, source.connectionId(), source.kind().path(), source.providerAccountId());
            return new Grant(connection, fence.lifecycleGeneration(), fence.credentialGeneration());
        });
    }
}
