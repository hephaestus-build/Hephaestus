package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitor;

/** Changes to repository monitors, for the code of GitHub and GitLab. Shared code uses {@link RepositoryMonitors}. */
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
}
