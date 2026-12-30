package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitor;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** Changes to repository monitors. Every command joins the caller's transaction. */
public interface RepositoryMonitorCommands {
    /**
     * Adds a monitor and writes it at once, so a path or id that another monitor of the workspace holds fails here.
     * Joins the caller's transaction.
     *
     * @throws de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException if the workspace does not exist
     */
    RepositoryToMonitor add(long workspaceId, long connectionId, String nameWithOwner, long nativeId);

    /** Renames the monitor and writes it at once. Joins the caller's transaction. */
    void rename(long workspaceId, long monitorId, String nameWithOwner);

    /** Removes the monitor and writes it at once. Joins the caller's transaction. */
    void remove(long workspaceId, long monitorId);

    /** Removes the monitors of this connection, or of the whole workspace for a purge. Flushes before return. */
    void clear(long workspaceId, @Nullable Long connectionId);

    /**
     * Replaces the paths that count as generated for these monitors. A monitor of another workspace is left as it is.
     * Joins the caller's transaction.
     */
    void patchGeneratedPaths(long workspaceId, Map<Long, List<String>> paths);
}
