package de.tum.cit.aet.hephaestus.workspaces.spi;

import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;

/** Starts the sync of a workspace when the server starts or an admin resumes the workspace. Work implements it. */
public interface WorkspaceSyncStart {
    /**
     * Whether the workspace has an active source whose access the provider does not suspend. The end of a suspension
     * starts a sync of its own.
     */
    boolean hasSource(long workspaceId);

    /**
     * Brings the workspace up to date. It starts nothing without a source, or while the source needs a stored token that
     * is missing or not readable. A job conflict or a temporary failure can propagate so the registry can retry a resume.
     *
     * @param fullSync false for only the work that must not wait for the next sync, such as which repositories the
     *     workspace follows
     */
    void start(WorkspaceContext workspace, boolean fullSync);
}
