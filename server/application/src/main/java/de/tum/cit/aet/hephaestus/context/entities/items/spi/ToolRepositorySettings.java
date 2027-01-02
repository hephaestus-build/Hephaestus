package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ToolRepositories.Reach;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** The part of {@link ToolRepositories} that adds a monitor and changes what is set for it. */
interface ToolRepositorySettings {
    /**
     * Adds a monitor. A path or native id that another monitor of the connection holds fails here.
     *
     * @return empty if the workspace has no such connection to this tool
     */
    Optional<RepositoryMonitor> add(long workspaceId, long connectionId, String path, long nativeId);

    /** @return whether this tool has the monitor in the workspace */
    boolean rename(long workspaceId, long monitorId, String path);

    /** Also includes a repository whose chosen connection is paused. */
    List<Reach> reachedBySeveral(long workspaceId);

    /** Replaces the paths that count as generated, by the id of the monitor. */
    void patchGeneratedPaths(long workspaceId, Map<Long, List<String>> paths);
}
