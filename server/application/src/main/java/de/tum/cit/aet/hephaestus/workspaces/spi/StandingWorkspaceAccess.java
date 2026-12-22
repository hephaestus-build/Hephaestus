package de.tum.cit.aet.hephaestus.workspaces.spi;

/**
 * Whether an account still has the access that a request was admitted with, for work that outlives the request, such as
 * an open event stream.
 */
public interface StandingWorkspaceAccess {

    /**
     * Whether the account may administer the workspace now, as {@code RequireAtLeastWorkspaceAdmin} admits it on a
     * request: an active account, in a workspace that serves its routes, with an admin or owner membership or as an
     * instance admin. It reads the rows, never a session token. It asks for no passkey and records no elevation.
     */
    boolean mayAdminister(long workspaceId, long accountId);
}
