package de.tum.cit.aet.hephaestus.connections.connection;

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
    public Optional<ConnectionFencingToken> fenceActiveInstallation(long workspaceId, long installationId) {
        return connections
                .findActiveInstallationForUpdateAndIncrementVersion(workspaceId, installationId)
                .map(Connection::fencingToken);
    }
}
