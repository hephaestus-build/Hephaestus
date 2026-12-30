package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitor;
import java.util.List;
import java.util.Optional;

/**
 * The stored monitors of a workspace with their sync state, for the code of GitHub and GitLab. Shared code asks {@link
 * RepositoryMonitors}.
 */
public interface WorkspaceRepositoryMonitors {
    List<RepositoryToMonitor> monitors(long workspaceId);

    /** The workspace's monitors of the repository with this provider-stable id. */
    List<RepositoryToMonitor> monitorsOf(long workspaceId, long connectionId, long nativeId);

    /** The workspace's one monitor of the repository with this provider-stable id. */
    Optional<RepositoryToMonitor> monitorOf(long workspaceId, long connectionId, long nativeId);

    /** The workspace's monitors of a mirrored repository. */
    List<RepositoryToMonitor> monitorsOfRepository(long workspaceId, long repositoryId);

    boolean monitorsPath(long workspaceId, long connectionId, String nameWithOwner);
}
