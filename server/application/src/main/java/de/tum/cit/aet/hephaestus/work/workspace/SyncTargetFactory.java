package de.tum.cit.aet.hephaestus.work.workspace;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.AuthMode;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionSources;
import de.tum.cit.aet.hephaestus.connections.api.SourceCredentials;
import de.tum.cit.aet.hephaestus.connections.connection.GitHubSource;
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
 * <p>Read the current source and its credential within the caller's transaction on each invocation.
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
     * @return the SyncTarget, or empty when the workspace has no active SCM connection to authenticate with
     */
    public static Optional<SyncTarget> create(
            Workspace workspace, RepositoryToMonitor rtm, ConnectionSources sources, SourceCredentials credentials) {
        long workspaceId = workspace.getId();
        var github = sources.findActiveGitHub(workspaceId);
        if (github.isEmpty() && sources.findActiveGitLab(workspaceId).isEmpty()) return Optional.empty();

        AuthMode authMode = github.map(GitHubSource::authMode).orElse(AuthMode.PERSONAL_ACCESS_TOKEN);
        Long installationId = github.map(GitHubSource::installationId).orElse(null);
        String personalAccessToken = authMode == AuthMode.PERSONAL_ACCESS_TOKEN
                ? credentials
                        .findActiveBearerToken(
                                workspaceId, github.isPresent() ? IntegrationKind.GITHUB : IntegrationKind.GITLAB)
                        .map(BearerToken::token)
                        .orElse(null)
                : null;

        return Optional.of(new SyncTarget(
                rtm.getId(),
                workspaceId,
                installationId,
                personalAccessToken,
                authMode,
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
