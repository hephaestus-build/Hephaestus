package de.tum.cit.aet.hephaestus.workspaces.spi;

/** Closes a workspace when its last active source ends at the provider. */
public interface AccountWorkspaces {
    /**
     * Pauses the workspace because the app that it used was uninstalled. Nothing is erased.
     *
     * @return whether the status changed
     * @throws de.tum.cit.aet.hephaestus.workspaces.exception.WorkspaceLifecycleViolationException if the workspace is purged
     */
    boolean close(long workspaceId);
}
