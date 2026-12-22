package de.tum.cit.aet.hephaestus.connections.api;

import de.tum.cit.aet.hephaestus.connections.connection.OutlineSource;
import java.util.List;
import java.util.Optional;

/**
 * The Outline connections of a workspace, without credentials, and the GitLab group that a reconnect must keep. A row
 * with settings for a different provider grants no source. {@link SourceConnections} answers for GitHub and GitLab.
 */
public interface ConnectionSources {
    /** The group of the disconnected connection to {@code serverUrl}, which a reconnect must keep. */
    Optional<Long> findDisconnectedGitLabGroup(long workspaceId, String serverUrl);

    List<OutlineSource> findActiveOutline(long workspaceId);

    /** Includes uninstalled connections for identity and document projection. */
    Optional<OutlineSource> findOutline(long workspaceId, long connectionId);
}
