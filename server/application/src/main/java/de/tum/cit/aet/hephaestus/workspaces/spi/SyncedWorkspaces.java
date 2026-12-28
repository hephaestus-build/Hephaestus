package de.tum.cit.aet.hephaestus.workspaces.spi;

import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** Workspaces as the sync of their repositories reads them. */
public interface SyncedWorkspaces {
    /** The workspace, unlocked. Unlike {@link WorkspaceLookup#find}, this also returns a personal space. */
    Optional<SyncedWorkspace> find(long workspaceId);

    default Optional<SyncedWorkspace> findTeam(long workspaceId) {
        return find(workspaceId).filter(workspace -> !workspace.personal());
    }

    /** Every team workspace, in each status. */
    List<SyncedWorkspace> teams();

    /**
     * The one team workspace whose source account has this login, ignoring case. Fails if several have it. A login
     * alone does not name the tool: accounts of two tools can share one.
     */
    Optional<Long> idByAccountLogin(String accountLogin);

    /**
     * @param accountLogin the login of the source account
     * @param active whether the workspace has the status ACTIVE
     */
    record SyncedWorkspace(
            long id,
            String slug,
            String displayName,
            @Nullable String accountLogin,
            @Nullable Long organizationId,
            boolean active,
            boolean personal) {}
}
