package de.tum.cit.aet.hephaestus.workspaces.spi;

/**
 * Closes the workspace of an installation that its provider reports as uninstalled. A closed workspace is suspended and
 * keeps its data. It reopens when the same account installs the app again: {@link WorkspaceLocks#lockForNewInstallation}
 * does that for an organization, and {@link #reopen} for a personal account.
 */
public interface WorkspaceClosing {
    /**
     * Pauses the workspace because the installation it uses was uninstalled. Nothing is erased.
     *
     * @return whether the status changed
     * @throws de.tum.cit.aet.hephaestus.workspaces.exception.WorkspaceLifecycleViolationException if the workspace is purged
     */
    boolean close(long workspaceId);

    /**
     * Ends the closing, because a new installation asks for the workspace. An admin or provider pause stays, and a
     * workspace that is not closed stays as it is.
     */
    void reopen(long workspaceId);

    /** Whether the uninstall of its GitHub App closed the workspace, until the App is installed again. */
    boolean isClosed(long workspaceId);

    /** Whether an owner deleted the workspace and the deletion has not ended. It also ends each connection made since. */
    boolean isBeingDeleted(long workspaceId);
}
