package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.connections.api.InstallationConnections;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositoryReadersProvider.Credential;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Fleet inventory for connection reconciliation; each write binds its captured authority to a workspace. */
@Service
@RequiredArgsConstructor
class ConnectionMaintenanceQueries implements InstallationConnections {
    private final ConnectionRepository connections;

    @Override
    @Transactional(readOnly = true)
    @WorkspaceAgnostic(
            "Installation reconciliation captures its workspace before provider I/O and revalidates before writes")
    public Optional<InstallationSnapshot> findActiveInstallationSnapshot(long installationId) {
        return connections.findActiveInstallationSnapshot(Long.toString(installationId));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Credential> fenceActiveInstallation(long workspaceId, long installationId) {
        return connections
                .findActiveInstallationForUpdateAndIncrementVersion(workspaceId, Long.toString(installationId))
                .map(connection -> new Credential(
                        connection.getId(),
                        connection.getCredentialsGeneration(),
                        connection.getLifecycleGeneration()));
    }
}
