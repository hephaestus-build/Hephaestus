package de.tum.cit.aet.hephaestus.organizations.workspaces;

import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace.WorkspaceStatus;
import java.time.Instant;

/**
 * Puts a test workspace into a status through its transitions. Only a test marks a workspace purged without the purge:
 * production purges through {@link WorkspaceLifecycleService}, which first erases the workspace's data.
 */
public final class WorkspaceStatusFixture {

    private WorkspaceStatusFixture() {}

    public static Workspace markPurged(Workspace workspace) {
        workspace.markPurged();
        return workspace;
    }

    /** An owner deletes the workspace, and the deletion has not ended. */
    public static Workspace requestDeletion(Workspace workspace) {
        workspace.requestDeletion(Instant.now());
        return workspace;
    }

    public static Workspace withStatus(Workspace workspace, WorkspaceStatus status) {
        switch (status) {
            case ACTIVE -> workspace.resume();
            case SUSPENDED -> workspace.suspend();
            case PURGED -> workspace.markPurged();
        }
        return workspace;
    }
}
