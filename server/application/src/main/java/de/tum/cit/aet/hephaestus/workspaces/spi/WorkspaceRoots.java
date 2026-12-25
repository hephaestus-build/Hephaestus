package de.tum.cit.aet.hephaestus.workspaces.spi;

import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.RepositorySelection;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import org.jspecify.annotations.Nullable;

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

    /**
     * @return whether the status changed
     * @throws de.tum.cit.aet.hephaestus.workspaces.exception.WorkspaceLifecycleViolationException if the workspace is purged
     */
    boolean suspend(long workspaceId);

    /** Clears the provider pause. Returns whether the workspace became active. */
    boolean resume(long workspaceId);

    void selectRepositories(long workspaceId, RepositorySelection selection);

    void renameAccount(long workspaceId, String accountLogin);

    void linkOrganization(long workspaceId, long organizationId);

    /** Unbinds the organization and writes it at once, so a following count of its workspaces sees it. */
    void unlinkOrganization(long workspaceId);

    /** Creates a workspace under a slug that the caller validated and allocated. */
    Workspace create(
            String slug,
            String displayName,
            String accountLogin,
            AccountType accountType,
            @Nullable Long ownerAccountId);
}
