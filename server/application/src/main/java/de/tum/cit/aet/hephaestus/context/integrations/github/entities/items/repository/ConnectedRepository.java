package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository;

import de.tum.cit.aet.hephaestus.organizations.workspaces.resource.ResourceReaders;
import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.List;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;
import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** A repository that a workspace takes from GitHub through one connection, with the state of its sync. */
@Entity
// Recent-sync timestamp writes must not restore historical checkpoints from an earlier snapshot.
@DynamicUpdate
@Table(
        schema = "github",
        name = "connected_repository",
        indexes = @Index(name = "idx_connected_repository_provider_native", columnList = "server_id,native_id,id"),
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uk_connected_repository_workspace_id",
                    columnNames = {"workspace_id", "id"}),
            @UniqueConstraint(
                    name = "uk_connected_repository_native",
                    columnNames = {"workspace_id", "connection_id", "native_id"})
        })
@Getter
@Setter
@NoArgsConstructor
@ToString
public class ConnectedRepository {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, updatable = false)
    private long connectionId;

    /** A disconnect keeps the provider that issued the native ID. This key alone cannot confer access. */
    @Column(nullable = false, updatable = false)
    private long serverId;

    /**
     * Whether an admin chose this connection to review and write in a repository that several connections of the
     * workspace reach. A partial unique index allows one for each repository, so only
     * {@link ConnectedRepositoryRepository#chooseToAct} writes it, after {@code clearChosenToAct}.
     */
    @Column(nullable = false, insertable = false, updatable = false, columnDefinition = "boolean default false")
    @Setter(AccessLevel.NONE)
    private boolean chosenToAct;

    @NonNull
    private String nameWithOwner;

    /**
     * The provider's stable numeric repository id ({@code repository.id}). Unlike {@link #nameWithOwner} — which the provider rewrites on a
     * rename/transfer and which, once stale, silently severs the per-workspace provider inbox filter and the
     * name-keyed reconciliation lookup — the native id never changes for the life of the repository.
     * It is the identity of record used to re-key {@code nameWithOwner} after an upstream rename.
     *
     * <p>The ID is unique within the connection. A proof can expire without changing that owner.
     */
    @Column(nullable = false)
    private Long nativeId;

    /** Review policy independent of repository coverage selection and provider sync state. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "generated_paths", nullable = false, columnDefinition = "jsonb")
    private List<String> generatedPaths = List.of();

    private Instant repositorySyncedAt;

    @Nullable
    private Instant repositoryVisibilityConfirmedAt;

    // Only the observation store supplies this proof during a rolling update.
    @Column(insertable = false, updatable = false)
    private @Nullable Instant publicObservationAt;

    /** Database time of the current proof generation, used to order queued provider snapshots. */
    @Column(nullable = false, insertable = false, updatable = false)
    @Setter(AccessLevel.NONE)
    private @Nullable Instant proofGenerationAt;

    /**
     * Database time of the last change of the readers' class or proof state. A pending proof that moves from one
     * pending reason to another keeps waiting, so the time stays. A trigger writes it on every path; operators read
     * how long a proof has waited from it, and no decision reads it.
     */
    @Column(nullable = false, insertable = false, updatable = false)
    @Setter(AccessLevel.NONE)
    private @Nullable Instant proofChangedAt;

    /**
     * The connection and the number of its access that the stored proof was made with, or null for none. The view
     * {@code github.repository_proof} compares both with the connection as it is now, and only a proof with both counts.
     */
    @Column(insertable = false, updatable = false)
    @Setter(AccessLevel.NONE)
    private @Nullable Long proofConnectionId;

    @Column(insertable = false, updatable = false)
    @Setter(AccessLevel.NONE)
    private @Nullable Long proofAccessGeneration;

    /**
     * Who on the provider can see this resource, as far as Hephaestus has proven it. It can be the proof of an earlier
     * access, so a reader asks the view {@code github.repository_proof}.
     */
    @Embedded
    @Setter(AccessLevel.NONE)
    private ResourceReaders readers = new ResourceReaders();

    private Instant labelsSyncedAt;
    private Instant milestonesSyncedAt;
    private Instant collaboratorsSyncedAt;

    // The time up to which issues have been synced in the recent sync
    private Instant issuesSyncedAt;

    // The time up to which pull requests have been synced in the recent sync
    private Instant pullRequestsSyncedAt;

    @Column(length = 2048)
    private @Nullable String recentSyncError;

    @Column(length = 2048)
    private @Nullable String historicalBackfillSyncError;

    /** Availability queries own these writes so ordinary monitor edits cannot overwrite a concurrent reservation. */
    @Column(updatable = false)
    private @Nullable Instant unavailableSince;

    /** Earliest metadata recheck after consecutive unavailable responses. */
    @Column(updatable = false)
    private @Nullable Instant unavailableRetryAt;

    public @Nullable String getSyncErrorSummary() {
        if (unavailableSince != null) {
            return "Repository not found or not accessible";
        }
        if (recentSyncError == null) {
            return historicalBackfillSyncError;
        }
        return historicalBackfillSyncError == null
                ? recentSyncError
                : recentSyncError + "; " + historicalBackfillSyncError;
    }

    /**
     * The highest issue number discovered in the repository for backfill tracking.
     * Set when issue backfill starts, used to know when issue backfill is complete.
     */
    private Integer issueBackfillHighWaterMark;

    /**
     * The lowest issue number that was successfully backfilled in the current batch.
     * Issue backfill works backwards from highWaterMark down to 1 (CREATED_AT DESC).
     * When this reaches 0, issue backfill is complete.
     */
    private Integer issueBackfillCheckpoint;

    /**
     * The highest pull request number discovered in the repository for backfill tracking.
     * Set when pull request backfill starts, used to know when pull request backfill is complete.
     */
    private Integer pullRequestBackfillHighWaterMark;

    /**
     * The lowest pull request number that was successfully backfilled in the current batch.
     * Pull request backfill works backwards from highWaterMark down to 1 (CREATED_AT DESC).
     * When this reaches 0, pull request backfill is complete.
     */
    private Integer pullRequestBackfillCheckpoint;

    /**
     * When the backfill was last run. Used for cooldown between backfill batches.
     */
    private Instant backfillLastRunAt;

    /**
     * Pagination cursor for issue sync. Persisted to allow resumption if sync
     * fails mid-pagination. Cleared when sync completes successfully.
     */
    private @Nullable String issueSyncCursor;

    /**
     * Pagination cursor for pull request sync. Persisted to allow resumption if sync
     * fails mid-pagination. Cleared when sync completes successfully.
     */
    private @Nullable String pullRequestSyncCursor;

    /**
     * Where the recent issue sync resumes a window that had more changed issues than one run may read: a cursor into
     * GitHub's newest-first list. Null while no window is open. The backfill's cursor is {@link #issueSyncCursor}.
     */
    private @Nullable String issueRecentCursor;

    /** When the open recent issue window started. The issue watermark moves here once the window is read. */
    private @Nullable Instant issueRecentWindowStart;

    /** As {@link #issueRecentCursor}, for pull requests. */
    private @Nullable String pullRequestRecentCursor;

    /** As {@link #issueRecentWindowStart}, for pull requests. */
    private @Nullable Instant pullRequestRecentWindowStart;

    @Column(name = "workspace_id", nullable = false)
    private Long workspaceId;

    /** Provider count at the last restart; another row-count repair waits for that gap to be filled. */
    @Nullable
    private Integer backfillRepairProviderCount;

    /**
     * Checks if issue backfill has been initialized (high water mark set).
     * @return true if issue backfill tracking has been initialized
     */
    public boolean isIssueBackfillInitialized() {
        return issueBackfillHighWaterMark != null;
    }

    /**
     * Checks if pull request backfill has been initialized (high water mark set).
     * @return true if pull request backfill tracking has been initialized
     */
    public boolean isPullRequestBackfillInitialized() {
        return pullRequestBackfillHighWaterMark != null;
    }

    /**
     * Checks if backfill has been initialized for either issues or pull requests.
     * @return true if any backfill tracking has been initialized
     */
    public boolean isBackfillInitialized() {
        return isIssueBackfillInitialized() || isPullRequestBackfillInitialized();
    }

    /**
     * Checks if issue backfill has completed.
     * Complete when checkpoint is 0 or high water mark is 0 (empty).
     * @return true if issue backfill finished or there were no issues to backfill
     */
    public boolean isIssueBackfillComplete() {
        if (!isIssueBackfillInitialized()) {
            return false;
        }
        return issueBackfillHighWaterMark == 0 || (issueBackfillCheckpoint != null && issueBackfillCheckpoint <= 0);
    }

    /**
     * Checks if pull request backfill has completed.
     * Complete when checkpoint is 0 or high water mark is 0 (empty).
     * @return true if pull request backfill finished or there were no pull requests to backfill
     */
    public boolean isPullRequestBackfillComplete() {
        if (!isPullRequestBackfillInitialized()) {
            return false;
        }
        return (pullRequestBackfillHighWaterMark == 0
                || (pullRequestBackfillCheckpoint != null && pullRequestBackfillCheckpoint <= 0));
    }

    /**
     * Checks if all backfill has completed (both issues and pull requests).
     * @return true if both issue and pull request backfill finished
     */
    public boolean isBackfillComplete() {
        return isIssueBackfillComplete() && isPullRequestBackfillComplete();
    }

    /**
     * Returns the number of issues remaining to backfill.
     * @return issues remaining, or 0 if not initialized or complete
     */
    public int getIssueBackfillRemaining() {
        if (!isIssueBackfillInitialized() || issueBackfillHighWaterMark == 0) {
            return 0;
        }
        if (issueBackfillCheckpoint == null) {
            return issueBackfillHighWaterMark;
        }
        return Math.max(0, issueBackfillCheckpoint);
    }

    /**
     * Returns the number of pull requests remaining to backfill.
     * @return pull requests remaining, or 0 if not initialized or complete
     */
    public int getPullRequestBackfillRemaining() {
        if (!isPullRequestBackfillInitialized() || pullRequestBackfillHighWaterMark == 0) {
            return 0;
        }
        if (pullRequestBackfillCheckpoint == null) {
            return pullRequestBackfillHighWaterMark;
        }
        return Math.max(0, pullRequestBackfillCheckpoint);
    }

    /**
     * Returns the total number of items remaining to backfill (issues + pull requests).
     * @return total items remaining
     */
    public int getBackfillRemaining() {
        return getIssueBackfillRemaining() + getPullRequestBackfillRemaining();
    }
}
