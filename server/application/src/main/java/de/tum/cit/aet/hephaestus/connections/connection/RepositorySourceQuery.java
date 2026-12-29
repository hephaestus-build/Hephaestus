package de.tum.cit.aet.hephaestus.connections.connection;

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

    @Override
    public Optional<Grant> renewed(Grant start) {
        return source(start.connection().workspaceId(), Use.REQUEST)
                .map(Source::grant)
                .filter(next -> next.connection().equals(start.connection())
                        && next.lifecycleGeneration() == start.lifecycleGeneration()
                        && next.credentialGeneration() > start.credentialGeneration());
    }

    @Override
    public Optional<Source> source(long workspaceId, Use use) {
        var selected = switch (use) {
            case ACTIVE -> sources.findActive(workspaceId);
            case REQUEST -> sources.findForRequests(workspaceId);
        };
        return selected.map(source -> {
            var fence = source.fencingToken();
            var connection = new Connection(
                    workspaceId, source.connectionId(), source.kind().path(), source.providerAccountId());
            return new Source(new Grant(connection, fence.lifecycleGeneration(), fence.credentialGeneration()));
        });
    }
}
