package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitor;
import java.util.List;
import java.util.Optional;

/**
 * The repositories that a workspace monitors. The SCM adapters read a monitor's sync state from the returned rows;
 * only {@link RepositoryMonitorCommands} changes a monitor's identity.
 */
public interface WorkspaceRepositoryMonitors {
    List<RepositoryToMonitor> monitors(long workspaceId);

    /** The workspace's monitors of the repository with this provider-stable id. */
    List<RepositoryToMonitor> monitorsOf(long workspaceId, long connectionId, long nativeId);

    /** The workspace's monitors of a mirrored repository. */
    List<RepositoryToMonitor> monitorsOfRepository(long workspaceId, long repositoryId);

    boolean monitorsPath(long workspaceId, long connectionId, String nameWithOwner);

    /** Whether a monitor other than {@code exceptMonitorId} holds the path. */
    boolean monitorsPathElsewhere(long workspaceId, long connectionId, String nameWithOwner, long exceptMonitorId);

    /** The workspace's one monitor of the repository with this provider-stable id. */
    Optional<RepositoryToMonitor> monitorOf(long workspaceId, long connectionId, long nativeId);

    Optional<RepositoryToMonitor> monitorAt(long workspaceId, long connectionId, String nameWithOwner);

    /** The mirrored repositories that the workspace's monitors read. */
    List<Long> workspaceSourceRepositoryIds(long workspaceId);
}
