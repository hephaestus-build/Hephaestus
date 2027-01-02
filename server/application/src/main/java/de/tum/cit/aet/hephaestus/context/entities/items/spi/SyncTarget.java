package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * A repository that a workspace syncs.
 *
 * @param unavailableSince since when the provider does not show the repository, or null
 * @param issueBackfillHighWaterMark the highest number when the backfill started; the checkpoint counts down to 0
 * @param nativeId the provider's own id. It stays the same after a rename or a transfer, so the sync finds the
 *     repository by it. A missing name alone never proves that stored work can be deleted
 */
public record SyncTarget(
        Long id,
        Long scopeId,
        Long connectionId,
        Long nativeId,
        String repositoryNameWithOwner,
        @Nullable Instant lastLabelsSyncedAt,
        @Nullable Instant lastMilestonesSyncedAt,
        @Nullable Instant lastIssuesSyncedAt,
        @Nullable Instant lastPullRequestsSyncedAt,
        @Nullable Instant lastCollaboratorsSyncedAt,
        @Nullable Instant lastFullSyncAt,
        @Nullable Instant unavailableSince,
        @Nullable String recentSyncError,
        @Nullable Integer issueBackfillHighWaterMark,
        @Nullable Integer issueBackfillCheckpoint,
        @Nullable Integer pullRequestBackfillHighWaterMark,
        @Nullable Integer pullRequestBackfillCheckpoint,
        @Nullable Instant backfillLastRunAt,
        @Nullable String issueSyncCursor,
        @Nullable String pullRequestSyncCursor,
        @Nullable RecentWindow issueRecentWindow,
        @Nullable RecentWindow pullRequestRecentWindow) {
    /** A complete outcome from this job can be used again after a takeover. */
    public boolean readSince(@Nullable Instant start) {
        return start != null && lastFullSyncAt != null && !lastFullSyncAt.isBefore(start);
    }

    /** A watermark can be saved before the repository repairs and outcome. */
    public boolean hasUnfinishedRecentRead() {
        return lastFullSyncAt == null
                || issueRecentWindow != null
                || pullRequestRecentWindow != null
                || lastIssuesSyncedAt == null
                || lastPullRequestsSyncedAt == null
                || lastIssuesSyncedAt.isAfter(lastFullSyncAt)
                || lastPullRequestsSyncedAt.isAfter(lastFullSyncAt);
    }

    /** @return true if issue backfill has been initialized (high water mark captured) */
    public boolean isIssueBackfillInitialized() {
        return issueBackfillHighWaterMark != null;
    }

    /** @return true if pull request backfill has been initialized (high water mark captured) */
    public boolean isPullRequestBackfillInitialized() {
        return pullRequestBackfillHighWaterMark != null;
    }

    public boolean isBackfillInitialized() {
        return isIssueBackfillInitialized() || isPullRequestBackfillInitialized();
    }

    public boolean isIssueBackfillComplete() {
        return (isIssueBackfillInitialized()
                && (Integer.valueOf(0).equals(issueBackfillHighWaterMark)
                        || (issueBackfillCheckpoint != null && issueBackfillCheckpoint <= 0)));
    }

    public boolean isPullRequestBackfillComplete() {
        return (isPullRequestBackfillInitialized()
                && (Integer.valueOf(0).equals(pullRequestBackfillHighWaterMark)
                        || (pullRequestBackfillCheckpoint != null && pullRequestBackfillCheckpoint <= 0)));
    }

    public boolean isBackfillComplete() {
        return isIssueBackfillComplete() && isPullRequestBackfillComplete();
    }

    /** @return number of issues remaining to backfill */
    public int getIssueBackfillRemaining() {
        if (issueBackfillHighWaterMark == null || issueBackfillHighWaterMark == 0) return 0;
        if (issueBackfillCheckpoint == null) return issueBackfillHighWaterMark;
        return Math.max(0, issueBackfillCheckpoint);
    }

    /** @return number of pull requests remaining to backfill */
    public int getPullRequestBackfillRemaining() {
        if (pullRequestBackfillHighWaterMark == null || pullRequestBackfillHighWaterMark == 0) return 0;
        if (pullRequestBackfillCheckpoint == null) return pullRequestBackfillHighWaterMark;
        return Math.max(0, pullRequestBackfillCheckpoint);
    }

    public int getBackfillRemaining() {
        return getIssueBackfillRemaining() + getPullRequestBackfillRemaining();
    }
}
