package de.tum.cit.aet.hephaestus.work.workspace;

import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection.InstallationFacts;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.ConnectionStatus;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.connections.integrations.AuthMode;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider.SyncTarget;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunFence;
import java.time.Instant;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * Factory for creating SyncTarget instances from repository monitor entities.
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
     * @param rtm the repository to monitor entity
     * @return the SyncTarget, or empty when the monitor no longer has an active connection
     * @throws CredentialUnreadableException if no key of this server reads the stored token
     */
    public static Optional<SyncTarget> create(
            RepositoryToMonitor rtm, ActiveConnections sources, ConnectionStatus connectionStatus) {
        long workspaceId = rtm.getWorkspaceId();
        var source = sources.findActive(workspaceId, rtm.getConnectionId()).orElse(null);
        if (source == null || source.connectionId() != rtm.getConnectionId()) return Optional.empty();
        SyncRunFence.requireSource(workspaceId, source.fencingToken());
        // No call to the provider would work without the token, so an unreadable one ends the read of this connection.
        if (source.authMode() == AuthMode.ACCESS_TOKEN) connectionStatus.hasToken(workspaceId, source.connectionId());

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
                rtm.getRecentSyncError(),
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
