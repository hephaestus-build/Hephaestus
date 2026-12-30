package de.tum.cit.aet.hephaestus.workspaces.spi;

import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;

/** Work requests a sync when an admin resumes a workspace. */
public interface WorkspaceSyncStart {
    /** A waiting job continues. A missing source or an unreadable token prevents a new request. */
    void start(WorkspaceContext workspace);
}
