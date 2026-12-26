package de.tum.cit.aet.hephaestus.workspaces.spi;

import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Workspaces as the sync of their repositories reads them, and the times that the sync leaves on them. */
public interface SyncedWorkspaces {
    /** The workspace, unlocked. Unlike {@link WorkspaceLookup#find}, this also returns a personal space. */
    Optional<Workspace> find(long workspaceId);

    /** Every team workspace, in each status. */
    List<Workspace> teams();

    /**
     * The one team workspace whose source account has this login, ignoring case. Fails if several have it. A login
     * alone does not name the tool: accounts of two tools can share one.
     */
    Optional<Long> idByAccountLogin(String accountLogin);

    /** Records when the sync last read this part. Does nothing if the workspace is gone. */
    void recordSynced(long workspaceId, Part part, Instant syncedAt);

    enum Part {
        USERS,
        TEAMS,
        ISSUE_TYPES,
        ISSUE_DEPENDENCIES,
        SUB_ISSUES,
    }
}
