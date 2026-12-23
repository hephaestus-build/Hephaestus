package de.tum.cit.aet.hephaestus.workspaces.spi;

import de.tum.cit.aet.hephaestus.platform.errors.AccessForbiddenException;

/** The role check of an admin request to a workspace, for an effect that comes after the request. */
public interface WorkspaceAdmins {
    /**
     * Whether the active account is an admin or owner of the workspace, or an instance admin and the workspace is a team
     * workspace. Holds the account row until the caller's transaction ends. The caller holds the workspace row, which
     * each role change locks first. MANDATORY.
     */
    boolean hold(long workspaceId, long accountId);

    /** As {@link #hold}, for a change that an account may no longer make once it lost the role. */
    default void require(long workspaceId, long accountId) {
        if (!hold(workspaceId, accountId))
            throw new AccessForbiddenException(
                    "You can no longer manage this workspace, so Hephaestus changed nothing.");
    }
}
