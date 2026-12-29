package de.tum.cit.aet.hephaestus.workspaces.spi;

/** Ends authorizations that must not survive a pause, in the transaction that holds the workspace row. */
public interface WorkspaceActivity {
    void workspaceLeftActive(long workspaceId);
}
