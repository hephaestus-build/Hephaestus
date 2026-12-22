package de.tum.cit.aet.hephaestus.workspaces.spi;

/**
 * Closes the workspace of an installation that its provider reports as uninstalled. A closed workspace is suspended and
 * keeps its data. {@link WorkspaceLocks#lockForNewInstallation} reopens it when the same organization installs the app
 * again.
 */
public interface WorkspaceClosing {
    /**
     * Pauses the workspace because the installation it uses was uninstalled. Nothing is erased.
     *
     * @return whether the status changed
     * @throws de.tum.cit.aet.hephaestus.workspaces.exception.WorkspaceLifecycleViolationException if the workspace is purged
     */
    boolean close(long workspaceId);

    /** Whether the uninstall of its GitHub App closed the workspace, until the App is installed again. */
    boolean isClosed(long workspaceId);
}
