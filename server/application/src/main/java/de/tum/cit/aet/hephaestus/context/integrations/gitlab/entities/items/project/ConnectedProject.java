package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project;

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
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** A project that a workspace takes from GitLab through one connection, with the state of its sync. */
@Entity
// Recent-sync timestamp writes must not restore historical checkpoints from an earlier snapshot.
@DynamicUpdate
@Table(
        schema = "gitlab",
        name = "connected_project",
        indexes = @Index(name = "idx_connected_project_native", columnList = "server_id,native_id,id"),
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uk_connected_project_workspace",
                    columnNames = {"workspace_id", "id"}),
            @UniqueConstraint(
                    name = "uk_connected_project_native",
                    columnNames = {"workspace_id", "connection_id", "native_id"})
        })
@Getter
@Setter
@NoArgsConstructor
@ToString
public class ConnectedProject {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, updatable = false)
    private long connectionId;

    /** A disconnect keeps the provider that issued the native ID. This key alone cannot confer access. */
    @Column(nullable = false, updatable = false)
    private long serverId;

    @NonNull
    @Column(length = 512)
    private String pathWithNamespace;

    /**
     * GitLab's id of the project. GitLab rewrites {@link #pathWithNamespace} on a rename or a transfer, and this id
     * stays. It is unique within the connection. A proof can expire without changing that owner.
     */
    @Column(nullable = false)
    private Long nativeId;

    /**
     * Whether an admin chose this connection to review and write in a project that several connections of the workspace
     * reach. Only {@link ConnectedProjectRepository} writes it. A partial unique index allows one for each project.
     */
    @Column(nullable = false, insertable = false, updatable = false)
    @ColumnDefault("false")
    @Setter(AccessLevel.NONE)
    private boolean chosenToAct;

    /** Review policy independent of project coverage selection and provider sync state. */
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
     * {@code gitlab.project_proof} compares both with the connection as it is now, and only a proof with both counts.
     */
    @Column(insertable = false, updatable = false)
    @Setter(AccessLevel.NONE)
    private @Nullable Long proofConnectionId;

    @Column(insertable = false, updatable = false)
    @Setter(AccessLevel.NONE)
    private @Nullable Long proofAccessGeneration;

    /**
     * Who on the provider can see this resource, as far as Hephaestus has proven it. It can be the proof of an earlier
     * access, so a reader asks the view {@code gitlab.project_proof}.
     */
    @Embedded
    @Setter(AccessLevel.NONE)
    private ResourceReaders readers = new ResourceReaders();

    private Instant labelsSyncedAt;
    private Instant milestonesSyncedAt;
    private Instant collaboratorsSyncedAt;

    // The time up to which issues have been synced in the recent sync
    private Instant issuesSyncedAt;

    // The time up to which merge requests have been synced in the recent sync
    private Instant mergeRequestsSyncedAt;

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
     * The highest issue number discovered in the project for backfill tracking.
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
     * The highest merge request number discovered in the project for backfill tracking.
     * Set when merge request backfill starts, used to know when merge request backfill is complete.
     */
    private Integer mergeRequestBackfillHighWaterMark;

    /**
     * The lowest merge request number that was successfully backfilled in the current batch.
     * Pull request backfill works backwards from highWaterMark down to 1 (CREATED_AT DESC).
     * When this reaches 0, merge request backfill is complete.
     */
    private Integer mergeRequestBackfillCheckpoint;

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
     * Pagination cursor for merge request sync. Persisted to allow resumption if sync
     * fails mid-pagination. Cleared when sync completes successfully.
     */
    private @Nullable String mergeRequestSyncCursor;

    /**
     * Where the recent issue sync resumes a window that had more changed issues than one run may read: a cursor into
     * GitLab's newest-first list. Null while no window is open. The backfill's cursor is {@link #issueSyncCursor}.
     */
    private @Nullable String issueRecentCursor;

    /** When the open recent issue window started. The issue watermark moves here once the window is read. */
    private @Nullable Instant issueRecentWindowStart;

    /** As {@link #issueRecentCursor}, for merge requests. */
    private @Nullable String mergeRequestRecentCursor;

    /** As {@link #issueRecentWindowStart}, for merge requests. */
    private @Nullable Instant mergeRequestRecentWindowStart;

    @Column(name = "workspace_id", nullable = false)
    private Long workspaceId;

    /** GitLab's count at the last restart of the backfill. A gap in our count restarts it again only once that gap is filled. */
    private @Nullable Integer backfillRepairProviderCount;

    /**
     * Checks if issue backfill has been initialized (high water mark set).
     * @return true if issue backfill tracking has been initialized
     */
    public boolean isIssueBackfillInitialized() {
        return issueBackfillHighWaterMark != null;
    }

    /**
     * Checks if merge request backfill has been initialized (high water mark set).
     * @return true if merge request backfill tracking has been initialized
     */
    public boolean isMergeRequestBackfillInitialized() {
        return mergeRequestBackfillHighWaterMark != null;
    }

    /**
     * Checks if backfill has been initialized for either issues or merge requests.
     * @return true if any backfill tracking has been initialized
     */
    public boolean isBackfillInitialized() {
        return isIssueBackfillInitialized() || isMergeRequestBackfillInitialized();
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
     * Checks if merge request backfill has completed.
     * Complete when checkpoint is 0 or high water mark is 0 (empty).
     * @return true if merge request backfill finished or there were no merge requests to backfill
     */
    public boolean isMergeRequestBackfillComplete() {
        if (!isMergeRequestBackfillInitialized()) {
            return false;
        }
        return (mergeRequestBackfillHighWaterMark == 0
                || (mergeRequestBackfillCheckpoint != null && mergeRequestBackfillCheckpoint <= 0));
    }

    /**
     * Checks if all backfill has completed (both issues and merge requests).
     * @return true if both issue and merge request backfill finished
     */
    public boolean isBackfillComplete() {
        return isIssueBackfillComplete() && isMergeRequestBackfillComplete();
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
     * Returns the number of merge requests remaining to backfill.
     * @return merge requests remaining, or 0 if not initialized or complete
     */
    public int getMergeRequestBackfillRemaining() {
        if (!isMergeRequestBackfillInitialized() || mergeRequestBackfillHighWaterMark == 0) {
            return 0;
        }
        if (mergeRequestBackfillCheckpoint == null) {
            return mergeRequestBackfillHighWaterMark;
        }
        return Math.max(0, mergeRequestBackfillCheckpoint);
    }

    /**
     * Returns the total number of items remaining to backfill (issues + merge requests).
     * @return total items remaining
     */
    public int getBackfillRemaining() {
        return getIssueBackfillRemaining() + getMergeRequestBackfillRemaining();
    }
}
