package de.tum.cit.aet.hephaestus.connections.api;

import de.tum.cit.aet.hephaestus.connections.connection.GitHubSource;
import de.tum.cit.aet.hephaestus.connections.connection.GitLabSource;
import de.tum.cit.aet.hephaestus.connections.connection.OutlineSource;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** Source metadata without credentials. A row with settings for a different provider grants no source. */
public interface ConnectionSources {
    Optional<GitHubSource> findActiveGitHub(long workspaceId);

    /** Sync status can refer to an installation in any state. */
    Optional<GitHubSource> findGitHub(long workspaceId, long connectionId);

    Optional<GitLabSource> findActiveGitLab(long workspaceId);

    /** The group of the disconnected connection to {@code serverUrl}, which a reconnect must keep. */
    Optional<Long> findDisconnectedGitLabGroup(long workspaceId, String serverUrl);

    /** The requested connection can differ from the active one. */
    boolean isCredentialRevoked(long workspaceId, long connectionId);

    List<OutlineSource> findActiveOutline(long workspaceId);

    /** Includes uninstalled connections for identity and document projection. */
    Optional<OutlineSource> findOutline(long workspaceId, long connectionId);

    /** Only a unique active subscription on the route that received the delivery. */
    Optional<OutlineSource> findOutlineSubscription(@Nullable String subscriptionId, @Nullable String route);
}
