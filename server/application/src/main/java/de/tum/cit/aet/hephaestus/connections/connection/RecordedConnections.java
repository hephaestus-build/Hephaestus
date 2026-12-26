package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.platform.provider.SourceControlContract;
import java.util.List;
import java.util.Optional;
import org.springframework.modulith.NamedInterface;

/**
 * The GitHub and GitLab connections that a workspace has or had, for the work that an ended connection leaves: export,
 * erasure, late reports of the provider, and the status of a disconnected one. Work on present data asks
 * {@link ActiveConnections}.
 */
@SourceControlContract
@NamedInterface(name = "connection", propagate = false)
public interface RecordedConnections {
    /** The named connection of the workspace in any state. */
    Optional<RecordedConnection> find(long workspaceId, long connectionId);

    /** Every connection of the workspace in any state, the last activated one first. */
    List<RecordedConnection> findAll(long workspaceId);

    /**
     * The active connection of the workspace, or the one activated last when all are disconnected: what a disconnected
     * workspace still monitors comes from it.
     *
     * @throws IllegalStateException when two are active, which the database refuses
     */
    Optional<RecordedConnection> findLastActive(long workspaceId);

    /**
     * The workspace that holds the GitHub App installation, or else the latest that held it. A provider uninstall that
     * follows a disconnect still finds its workspace.
     */
    Optional<Long> findInstallationWorkspaceId(long installationId);
}
