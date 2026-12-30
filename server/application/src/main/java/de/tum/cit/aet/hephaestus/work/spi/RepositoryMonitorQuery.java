package de.tum.cit.aet.hephaestus.work.spi;

import java.util.List;

/** Facts of monitors that need no monitor row. */
public interface RepositoryMonitorQuery {
    /**
     * The workspaces that monitor this repository on this provider, including disconnected sources.
     */
    List<Long> workspacesMonitoring(long providerId, long nativeId);

    /** The workspaces that monitor a repository with exactly this name, in any state. */
    List<Long> workspacesMonitoringPath(String nameWithOwner);

    List<String> monitoredPaths(long workspaceId, long connectionId);

    /** The workspace's monitored repositories that the provider has not reported as missing. */
    List<MonitoredRepository> available(long workspaceId, long connectionId);

    /** {@code nativeId} is the provider's own ID. It stays when the repository moves, and its old name can name another. */
    record MonitoredRepository(String nameWithOwner, long nativeId) {}

    /** The monitors of the workspace with the paths that count as generated. */
    List<RepositorySettings> repositorySettings(long workspaceId);

    record RepositorySettings(long id, List<String> generatedPaths) {
        public RepositorySettings {
            generatedPaths = List.copyOf(generatedPaths);
        }
    }
}
