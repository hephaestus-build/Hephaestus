package de.tum.cit.aet.hephaestus.organizations.workspaces.spi;

/** Whether a workspace can run scheduled provider maintenance. */
public interface ActiveWorkspaceIds {
    /** Whether the workspace exists and is active. It joins the caller's transaction and opens none. */
    boolean isActive(long workspaceId);
}
