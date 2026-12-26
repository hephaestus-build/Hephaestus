package de.tum.cit.aet.hephaestus.work.workspace;

import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection.InstallationFacts;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.connections.provider.AuthMode;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider.SyncTarget;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.time.Instant;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * Factory for creating SyncTarget instances from workspace and repository monitor entities.
 *
 * <p>Read the source again in each transaction: a connection can end or change between two reads.
 */
public final class SyncTargetFactory {

    private SyncTargetFactory() {
        // Utility class - prevent instantiation
    }

    /**
     * Converts a RepositoryToMonitor to a SyncTarget for the sync service.
     *
     * @param workspace the workspace containing the repository monitor
     * @param rtm the repository to monitor entity
     * @return the SyncTarget, or empty when the workspace has no active SCM connection
     * @throws CredentialUnreadableException if no key of this server reads the stored token
     */
    public static Optional<SyncTarget> create(Workspace workspace, RepositoryToMonitor rtm, ActiveConnections sources) {
        long workspaceId = workspace.getId();
        var source = sources.findActive(workspaceId).orElse(null);
        if (source == null) return Optional.empty();
        // No call to the provider would work without the token, so an unreadable one ends the read of the workspace.
        if (source.authMode() == AuthMode.ACCESS_TOKEN) sources.hasToken(workspaceId, source.kind());

        return Optional.of(new SyncTarget(
                rtm.getId(),
                workspaceId,
                InstallationFacts.installationOf(source).orElse(null),
                source.authMode(),
                rtm.getNameWithOwner(),
                rtm.getLabelsSyncedAt(),
                rtm.getMilestonesSyncedAt(),
                rtm.getIssuesSyncedAt(),
                rtm.getPullRequestsSyncedAt(),
                rtm.getCollaboratorsSyncedAt(),
                rtm.getRepositorySyncedAt(),
                rtm.getIssueBackfillHighWaterMark(),
                rtm.getIssueBackfillCheckpoint(),
                rtm.getPullRequestBackfillHighWaterMark(),
                rtm.getPullRequestBackfillCheckpoint(),
                rtm.getBackfillLastRunAt(),
                rtm.getIssueSyncCursor(),
                rtm.getPullRequestSyncCursor(),
                recentWindow(rtm.getIssueRecentCursor(), rtm.getIssueRecentWindowStart()),
                recentWindow(rtm.getPullRequestRecentCursor(), rtm.getPullRequestRecentWindowStart()),
                rtm.getNativeId()));
    }

    private static SyncTargetProvider.@Nullable RecentWindow recentWindow(
            @Nullable String cursor, @Nullable Instant startedAt) {
        return cursor == null || startedAt == null ? null : new SyncTargetProvider.RecentWindow(cursor, startedAt);
    }
}
