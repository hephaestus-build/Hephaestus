package de.tum.cit.aet.hephaestus.workspaces.spi;

import java.util.List;

/** Active workspace roots for scheduling work across the instance. */
public interface ActiveWorkspaceIds {
    List<Long> activeWorkspaceIds();

    /** Whether the workspace exists and is active. It joins the caller's transaction and opens none. */
    boolean isActive(long workspaceId);
}
