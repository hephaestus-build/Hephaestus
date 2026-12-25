package de.tum.cit.aet.hephaestus.workspaces.spi;

import java.util.List;

/** Active workspace roots for scheduling work across the instance. */
public interface ActiveWorkspaceIds {
    List<Long> activeWorkspaceIds();

    /** The active workspaces of kind team: the ones whose models the start pass tests. */
    List<Long> activeTeamWorkspaceIds();

    /** Whether this team can run scheduled provider maintenance. */
    boolean isActiveTeam(long workspaceId);

    /** Whether the workspace exists and is active. It joins the caller's transaction and opens none. */
    boolean isActive(long workspaceId);
}
