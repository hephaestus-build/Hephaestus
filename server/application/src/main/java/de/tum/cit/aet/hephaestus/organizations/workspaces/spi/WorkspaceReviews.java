package de.tum.cit.aet.hephaestus.organizations.workspaces.spi;

/** The caller holds the active workspace and its administrator while setting the connection permission. */
public interface WorkspaceReviews {
    void enableReviews(long workspaceId);
}
