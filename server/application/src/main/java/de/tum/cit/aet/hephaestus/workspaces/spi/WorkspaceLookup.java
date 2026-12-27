package de.tum.cit.aet.hephaestus.workspaces.spi;

import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.spi.SyncedWorkspaces.SyncedWorkspace;
import java.util.List;
import java.util.Optional;

/**
 * Team workspaces as the source providers find them, without a lock. A returned workspace is for reading and for
 * handing on. A personal space has no provider and bootstraps nothing, so no method here returns one.
 */
public interface WorkspaceLookup {
    /** The workspace, unlocked, for a source provider's sync to hand on. */
    Optional<Workspace> find(long workspaceId);

    Optional<SyncedWorkspace> findTeam(long workspaceId);

    /** Read the team again from the database, including when the transaction already loaded it before a lock. */
    Optional<SyncedWorkspace> refreshTeam(long workspaceId);

    /** Contexts for system work in active team workspaces. */
    List<WorkspaceContext> activeContexts();

    Optional<SyncedWorkspace> findBySlug(String slug);

    /** The one workspace that binds the organization. */
    Optional<SyncedWorkspace> findByOrganization(long organizationId);

    /** The workspaces whose source account has this login, ignoring case. */
    List<SyncedWorkspace> findByAccountLogin(String accountLogin);

    /** Whether the instance has any team workspace. */
    boolean anyExists();

    /** For a single-workspace setup, the named team workspace or the first team workspace. */
    Optional<Workspace> findDefault(String slug);
}
