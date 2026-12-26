package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.workspaces.spi.RepositoryReadersProvider.Credential;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
class StoredInstallationConnections implements InstallationConnections {
    private final InstallationConnectionRepository connections;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Credential> fenceActiveInstallation(long workspaceId, long installationId) {
        return connections
                .findActiveInstallationForUpdateAndIncrementVersion(workspaceId, installationId)
                .map(connection -> new Credential(
                        connection.getId(),
                        connection.getCredentialsGeneration(),
                        connection.getLifecycleGeneration()));
    }
}
