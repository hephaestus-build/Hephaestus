package de.tum.cit.aet.hephaestus.workspaces.spi;

import de.tum.cit.aet.hephaestus.workspaces.Workspace;

/**
 * The tenant root as providers bind and shape it. Each command joins the caller's transaction and locks the
 * workspace row. Only the workspace module changes the row.
 */
public interface WorkspaceRoots {
    /**
     * Locks the workspace for a new connection attempt. A suspension permits repair, a purge ends all attempts. A
     * workspace that an owner deletes is refused too: the deletion would end the connection and remove it at the provider.
     *
     * @throws de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException if the workspace is purged or is being
     *     deleted
     */
    Workspace beginConnection(long workspaceId);

    void renameAccount(long workspaceId, String accountLogin);

    /**
     * Links the organization to a workspace that has none, if {@link #beginConnection} takes that workspace. So a
     * suspended workspace gets its link too.
     *
     * @return whether the workspace has this organization afterwards
     */
    boolean linkOrganization(long workspaceId, long organizationId);

    /** Unbinds the organization and writes it at once, so a following count of its workspaces sees it. */
    void unlinkOrganization(long workspaceId);
}
