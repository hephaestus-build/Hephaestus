package de.tum.cit.aet.hephaestus.connections.provider.github.connection;

import de.tum.cit.aet.hephaestus.connections.connection.InstallationConnections;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositoryReadersProvider.Credential;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery.WorkspaceState;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Fleet inventory for connection reconciliation; each write binds its captured authority to a workspace. */
@Service
@RequiredArgsConstructor
class StoredInstallationConnections implements InstallationConnections {
    private final GitHubConnectionRepository connections;
    private final WorkspaceSummaryQuery workspaces;

    @Override
    @Transactional(readOnly = true)
    public Optional<Long> findWorkspaceId(long installationId) {
        return connections.findWorkspaceId(installationId);
    }

    @Override
    @Transactional(readOnly = true)
    @WorkspaceAgnostic(
            "Installation reconciliation captures its workspace before provider I/O and revalidates before writes")
    public Optional<InstallationSnapshot> findActiveInstallationSnapshot(long installationId) {
        return connections
                .findActiveInstallationSnapshot(installationId)
                .filter(installation -> workspaces
                        .findState(installation.workspaceId())
                        .filter(WorkspaceState::active)
                        .isPresent());
    }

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
