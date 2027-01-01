package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ToolRepositories.Reach;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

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

    /**
     * The connections to each repository that at least two active connections of the workspace reach. The first one of a
     * repository reviews and writes there: the chosen one, or else the one that was connected first.
     */
    List<Reach> reachedBySeveral(long workspaceId);

    /** Lets this connection review and write in the repository. For null, no connection of the workspace is chosen. */
    void chooseToAct(long workspaceId, long repositoryId, @Nullable Long connectionId);

    /** Replaces the paths that count as generated, by the id of the monitor. */
    void patchGeneratedPaths(long workspaceId, Map<Long, List<String>> paths);
}
