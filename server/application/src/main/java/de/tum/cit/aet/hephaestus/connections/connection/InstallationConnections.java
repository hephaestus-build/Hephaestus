package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.platform.provider.SourceControlContract;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositoryReadersProvider.Credential;
import java.util.Optional;
import org.springframework.modulith.NamedInterface;

/** The connection that a GitHub App installation is bound to. */
@SourceControlContract
@NamedInterface(name = "connection", propagate = false)
public interface InstallationConnections {
    /**
     * The workspace that holds the installation, or else the latest that held it. A disconnected connection stays as
     * history, so a provider uninstall that follows a disconnect still finds its workspace.
     */
    Optional<Long> findWorkspaceId(long installationId);

    /** What an enumeration of the installation's repositories was started for. The workspace is active too. */
    Optional<InstallationSnapshot> findActiveInstallationSnapshot(long installationId);

    /**
     * Holds the connection and moves its version, so that an enumeration that started before this event is discarded,
     * also when the event changes nothing. Joins the caller's transaction. The caller holds the workspace row first.
     */
    Optional<Credential> fenceActiveInstallation(long workspaceId, long installationId);

    @NamedInterface(name = "connection", propagate = false)
    record InstallationSnapshot(Long connectionId, Long workspaceId, long lifecycleGeneration, Long version) {}
}
