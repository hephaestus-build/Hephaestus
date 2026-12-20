package de.tum.cit.aet.hephaestus.workspaces.spi;

import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitor;

/** Changes to repository monitors. Every command writes at once and joins the caller's transaction. */
public interface RepositoryMonitorCommands {
    /**
     * Adds a monitor and writes it at once, so a path or id that another monitor of the workspace holds fails here.
     * Joins the caller's transaction.
     *
     * @throws de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException if the workspace does not exist
     */
    RepositoryToMonitor add(long workspaceId, String nameWithOwner, long nativeId);

    /** Renames the monitor and writes it at once. Joins the caller's transaction. */
    void rename(long workspaceId, long monitorId, String nameWithOwner);

    /** Removes the monitor and writes it at once. Joins the caller's transaction. */
    void remove(long workspaceId, long monitorId);

    /** Removes every monitor of the workspace and writes it at once. Joins the caller's transaction. */
    void clear(long workspaceId);
}
