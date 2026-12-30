package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySelection;
import java.time.Instant;
import java.util.Collection;
import org.jspecify.annotations.Nullable;

/**
 * Which repositories a workspace follows, and when a sync last read what belongs to its whole source account. Each
 * answer is read from the database, never from an entity that the transaction loaded before.
 */
public interface WorkspaceSyncStates {
    /** Whether the workspace follows only the projects it selected. A workspace without a choice follows all of them. */
    boolean followsSelectedOnly(long workspaceId, long connectionId);

    /** Stores the choice in the caller's transaction. The caller holds the row of the workspace. */
    void select(long workspaceId, long connectionId, RepositorySelection selection);

    /** The organization and last sync times of this source. {@link #anyAwaitsTeamSync} is about the teams. */
    Times times(long workspaceId, ConnectionFencingToken source);

    /** Records when a sync last read this part. It locks the workspace and stores nothing if that is gone or purged. */
    void recordSynced(long workspaceId, ConnectionFencingToken source, Part part, Instant syncedAt);

    /** Whether one of these workspaces has not finished a sync that listed every team of its account after {@code since}. */
    boolean anyAwaitsTeamSync(Collection<Long> workspaceIds, long providerId, Instant since);

    record Times(
            @Nullable Long organizationId,
            @Nullable Instant issueTypes,
            @Nullable Instant issueDependencies,
            @Nullable Instant subIssues) {
        public static final Times NEVER = new Times(null, null, null, null);
    }

    enum Part {
        TEAMS,
        ISSUE_TYPES,
        ISSUE_DEPENDENCIES,
        SUB_ISSUES,
    }
}
