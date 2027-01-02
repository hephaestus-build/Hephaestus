package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The monitored repositories of one source-control tool. Each tool has one bean, and other code asks all of them through
 * {@link RepositoryMonitors}. The ids of monitors and stored repositories are unique over all tools. A method answers
 * nothing, and changes nothing, for a workspace, connection or id of another tool.
 *
 * <p>Every command joins the caller's transaction and writes at once.
 */
public interface ToolRepositories extends ToolRepositoryRemovals, ToolRepositorySettings {
    List<RepositoryMonitor> ofWorkspace(long workspaceId);

    /** The stored repositories that the monitors of the workspace's current sources cover, one for each monitor. */
    List<MonitoredRepository> repositories(long workspaceId);

    /** The monitors of this connection while it is the current source of its server, in the workspace. */
    List<RepositoryMonitor> ofSource(long workspaceId, long connectionId);

    Optional<RepositoryMonitor> find(long monitorId);

    Optional<RepositoryMonitor> find(long workspaceId, long connectionId, long nativeId);

    /** The case of {@code path} does not count. */
    Optional<RepositoryMonitor> findAt(long workspaceId, long connectionId, String path);

    /** The workspaces that monitor this repository of this server, also through a connection that ended. */
    List<Long> workspacesMonitoring(long serverId, long nativeId);

    /** The workspaces whose current source monitors a repository at exactly this path. */
    List<Long> workspacesMonitoringPath(String path);

    record Reach(
            long repositoryId,
            String path,
            long connectionId,
            long serverId,
            long nativeId,
            @Nullable Long chosenConnectionId,
            @Nullable Long actingConnectionId) {}
}
