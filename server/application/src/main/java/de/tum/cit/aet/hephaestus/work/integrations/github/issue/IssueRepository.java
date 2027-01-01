package de.tum.cit.aet.hephaestus.work.integrations.github.issue;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredRevision;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * All queries filter by repository ID, which inherently carries scope
 * through the repository -> workspace relationship chain.
 */
@WorkspaceAgnostic("SCM mirror rows are shared across workspaces; callers validate the provider or monitored scope")
@Transactional(readOnly = true)
public interface IssueRepository extends JpaRepository<Issue, Long> {

    /** Every workspace's mirror rows. Only tests call it, to check what sync stored; production code reads by scope. */
    @Override
    @WorkspaceAgnostic("Reads every workspace's mirror rows; only tests call it, to check what sync stored")
    long count();

    /** Every workspace's mirror rows. Only tests call it, to check what sync stored; production code reads by scope. */
    @Override
    @WorkspaceAgnostic("Reads every workspace's mirror rows; only tests call it, to check what sync stored")
    List<Issue> findAll();

    /** Deletes every workspace's mirror rows. Only tests call it, to start from an empty mirror. */
    @Transactional
    @Override
    @WorkspaceAgnostic("Deletes every workspace's mirror rows; only tests call it, to start from an empty mirror")
    void deleteAll();

    /**
     * Finds an issue (not a pull request) by repository ID and number.
     * Uses {@code TYPE(i) = Issue} to exclude PullRequest subclass rows, which is
     * necessary for GitLab where issues and merge requests have separate IID
     * namespaces (Issue #5 and MR !5 can coexist in the same project).
     *
     * @param repositoryId the repository ID
     * @param number the issue number within the repository
     * @return the issue if found
     */
    @WorkspaceAgnostic("Sync and review context load one shared mirror row of a repository they already hold: the"
            + " provider event's, or the reviewed work's, which the review reached through its workspace")
    @Query("""
        SELECT i
        FROM Issue i
        LEFT JOIN FETCH i.labels
        LEFT JOIN FETCH i.author
        LEFT JOIN FETCH i.assignees
        LEFT JOIN FETCH i.repository
        LEFT JOIN FETCH i.milestone
        WHERE i.repository.id = :repositoryId AND i.number = :number
        """)
    Optional<Issue> findByRepositoryIdAndNumber(@Param("repositoryId") long repositoryId, @Param("number") int number);

    @WorkspaceAgnostic("Reads the row of an indexed item; its repository is authorized before use")
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredRevision(
            i.id, false, i.repository.id, CASE WHEN i.deletedAt IS NULL THEN false ELSE true END,
            CAST(NULL AS string), CAST(NULL AS string), CAST(NULL AS string), i.title, i.body)
        FROM Issue i WHERE i.id = :id
        """)
    Optional<StoredRevision> findRevision(@Param("id") long id);

    @WorkspaceAgnostic("Reads the row of an indexed item; its repository is authorized before use")
    @Query("""
        SELECT i FROM Issue i
        LEFT JOIN FETCH i.author JOIN FETCH i.repository LEFT JOIN FETCH i.labels LEFT JOIN FETCH i.milestone
        LEFT JOIN FETCH i.issueType
        WHERE i.id = :id
        """)
    Optional<Issue> findStored(@Param("id") long id);

    /** The issues with these numbers, also those that GitHub no longer has. */
    @WorkspaceAgnostic("The reader holds the change of its workspace that names these numbers, and checks each answer")
    @Query("""
        SELECT i FROM Issue i
        LEFT JOIN FETCH i.author JOIN FETCH i.repository LEFT JOIN FETCH i.labels LEFT JOIN FETCH i.milestone
        LEFT JOIN FETCH i.issueType
        WHERE i.repository.id = :repositoryId AND i.number IN :numbers ORDER BY i.number
        """)
    List<Issue> findAllByRepositoryIdAndNumberIn(
            @Param("repositoryId") long repositoryId, @Param("numbers") Collection<Integer> numbers);

    /**
     * Locks the issue without loading it, so a compare with its stored state and the write after it are atomic. The
     * caller then reads it through {@link #findByRepositoryIdAndNumber}, which fetches what the compare needs.
     */
    @WorkspaceAgnostic("Sync locks one shared mirror row of a repository taken from the provider event")
    @Query(
            value = "SELECT id FROM github.issue WHERE repository_id = :repositoryId AND number = :number"
                    + " FOR NO KEY UPDATE",
            nativeQuery = true)
    Optional<Long> lockByRepositoryIdAndNumber(@Param("repositoryId") long repositoryId, @Param("number") int number);

    @Query("SELECT i FROM Issue i WHERE i.providerId = :providerId AND i.nativeId IN :nativeIds")
    List<Issue> findAllIssuesByProviderIdAndNativeIdIn(
            @Param("providerId") Long providerId, @Param("nativeIds") Collection<Long> nativeIds);

    /**
     * How many issues name {@code parentIssueId} as their parent, and how many of those are closed, as one
     * {@code [total, completed]} row: the rollup a provider that syncs only the parent link never supplies.
     * {@code TYPE(i) = Issue} keeps a pull request out of the count even if one ever carried a parent.
     */
    @Query(
            "SELECT COUNT(i) AS total, COALESCE(SUM(CASE WHEN i.state = :closed THEN 1 ELSE 0 END), 0) AS completed FROM Issue i WHERE i.parentIssue.id = :parentIssueId AND i.deletedAt IS NULL")
    ChildRollup countChildrenByParentIssueId(
            @Param("parentIssueId") long parentIssueId, @Param("closed") GitHubWork.State closed);

    /** Whether the stored children of the issue give these counts. Without stored children, nothing is known. */
    default boolean storedChildrenCount(long parentIssueId, int total, int completed) {
        var children = countChildrenByParentIssueId(parentIssueId, GitHubWork.State.CLOSED);
        return children.getTotal() > 0 && children.getTotal() == total && children.getCompleted() == completed;
    }

    interface ChildRollup {
        long getTotal();

        long getCompleted();
    }

    // A mirror id alone does not grant access. Check the path, native id and connected provider again at the write.
    String MONITORED_DISCUSSION = """
        i.deletedAt IS NULL AND EXISTS (
            SELECT 1 FROM Repository r, ConnectedRepository m
            WHERE r.id = i.repository.id AND m.workspaceId = :workspaceId AND m.nameWithOwner = r.nameWithOwner
                AND monitor_covers_repository(m.workspaceId, m.connectionId, m.nativeId, m.providerId, r.nativeId, r.providerId) = true
        )
        """;

    @Query("""
        SELECT i FROM Issue i LEFT JOIN FETCH i.author JOIN FETCH i.repository repo
        WHERE i.id = :id AND
        """ + MONITORED_DISCUSSION)
    Optional<Issue> findDiscussionTarget(@Param("workspaceId") long workspaceId, @Param("id") long id);

    /** A webhook can omit the count. Keep any count that a concurrent sync supplied. */
    @Modifying
    @Transactional
    @Query("""
        UPDATE Issue i SET i.commentsCount = :count
        WHERE i.id = :id AND i.commentsCount IS NULL AND
        """ + MONITORED_DISCUSSION)
    int supplyCommentCount(@Param("workspaceId") long workspaceId, @Param("id") long id, @Param("count") int count);

    /** The manual backfill repairs counts only within the workspace's monitored provider scope. */
    @Query("""
        SELECT (COUNT(i) > 0) FROM Issue i
        WHERE i.repository.id = :repositoryId
            AND i.deletedAt IS NULL AND i.commentsCount IS NULL
            AND EXISTS (
                SELECT 1 FROM ConnectedRepository m
                WHERE m.workspaceId = :workspaceId AND m.nameWithOwner = i.repository.nameWithOwner
                    AND monitor_covers_repository(m.workspaceId, m.connectionId, m.nativeId, m.providerId,
                        i.repository.nativeId, i.repository.providerId) = true
            )
        """)
    boolean existsUnknownCommentCount(@Param("workspaceId") long workspaceId, @Param("repositoryId") long repositoryId);

    @Query("SELECT i FROM Issue i LEFT JOIN FETCH i.repository WHERE i.id = :id")
    Optional<Issue> findByIdWithRepository(@Param("id") long id);

    /**
     * The issues of one repository that hold their number, visible and hidden, for a comparison with the provider's
     * complete list. Pull requests have a list of their own.
     *
     * <p>Returns no entities, because a repository can hold tens of thousands of issues.
     */
    @WorkspaceAgnostic("Sync reads one shared repository under its source grant")
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.work.integrations.github.issue.StoredItem(i.number, i.deletedAt)
        FROM Issue i WHERE i.repository.id = :repositoryId
        """)
    List<StoredItem> findStoredIssues(@Param("repositoryId") long repositoryId);

    /** The issues of {@link #findStoredIssues} with what their tool is asked for a proof of the deletion. */
    @WorkspaceAgnostic("Sync reads one shared repository under its source grant")
    @Query(
            "SELECT new de.tum.cit.aet.hephaestus.work.integrations.github.issue.StoredIssue(i.id, i.nativeId, i.number, author.nativeId, kind.name, i.lastSyncAt) FROM Issue i LEFT JOIN i.author author LEFT JOIN i.issueType kind WHERE i.repository.id = :repositoryId")
    List<StoredIssue> findIssuesToProve(@Param("repositoryId") long repositoryId);

    /** Removes the issue from the pull requests that close it. */
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("Removes the links to one shared mirror row by its key, in the transaction that deletes the row")
    @Modifying(flushAutomatically = true)
    @Query(value = "DELETE FROM github.pull_request_closing_issue WHERE issue_id = :issueId", nativeQuery = true)
    void deleteClosingLinks(@Param("issueId") long issueId);

    /**
     * Hides the issues of one repository that have these numbers. A row that is hidden already keeps its first time.
     *
     * @return the number of rows newly hidden
     */
    @WorkspaceAgnostic("Sync and the deletion sweep mark the shared mirror rows of one repository as deleted")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query(
            "UPDATE Issue i SET i.deletedAt = :deletedAt WHERE i.repository.id = :repositoryId AND i.number IN :numbers AND i.deletedAt IS NULL")
    int tombstoneIssuesByRepositoryIdAndNumbers(
            @Param("repositoryId") Long repositoryId,
            @Param("numbers") Collection<Integer> numbers,
            @Param("deletedAt") Instant deletedAt);

    /**
     * Shows issues again that a complete list named. An issue that something hid while the list was read stays hidden.
     *
     * @return the number of rows shown again
     */
    @WorkspaceAgnostic("The deletion sweep shows the shared mirror rows of one repository again")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query(
            "UPDATE Issue i SET i.deletedAt = NULL WHERE i.repository.id = :repositoryId AND i.number IN :numbers AND i.deletedAt < :before")
    int showIssues(
            @Param("repositoryId") Long repositoryId,
            @Param("numbers") Collection<Integer> numbers,
            @Param("before") Instant before);

    /**
     * Finds an issue by ID with its blockedBy collection eagerly loaded.
     * <p>
     * This is needed by dependency sync because the persistence context may have been
     * cleared by prior {@code upsertCore()} calls (via {@code clearAutomatically = true}),
     * which detaches entities and invalidates lazy proxies.
     *
     * @param id the issue ID
     * @return the issue with blockedBy eagerly loaded, if found
     */
    @Query("""
        SELECT i
        FROM Issue i
        LEFT JOIN FETCH i.blockedBy
        WHERE i.id = :id
        """)
    Optional<Issue> findByIdWithBlockedBy(@Param("id") Long id);

    /**
     * Stores the plain columns of an issue in one statement. Its key is the number in the repository, so two writers of
     * the same issue write one row. Labels and assignees are written after it.
     *
     * @return 1 if inserted or updated, 0 when the stored version is newer
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query(value = """
        INSERT INTO github.issue (
            native_id, provider_id, number, title, body, state, state_reason, html_url, is_locked,
            closed_at, comments_count, last_sync_at, created_at, updated_at,
            author_id, repository_id, milestone_id, issue_type_id,
            parent_issue_id, sub_issues_total, sub_issues_completed
        )
        VALUES (
            :nativeId, :providerId, :number, :title, :body, :state, :stateReason, :htmlUrl,
            COALESCE(:isLocked, false),
            :closedAt, :commentsCount, :lastSyncAt, :createdAt, :updatedAt,
            :authorId, :repositoryId, :milestoneId, :issueTypeId,
            :parentIssueId, :subIssuesTotal, :subIssuesCompleted
        )
        ON CONFLICT (repository_id, number) DO UPDATE SET
            -- A row that a list of numbers stored first gets the id of GitHub here.
            native_id = COALESCE(EXCLUDED.native_id, issue.native_id),
            title = EXCLUDED.title,
            body = EXCLUDED.body,
            state = EXCLUDED.state,
            state_reason = EXCLUDED.state_reason,
            html_url = EXCLUDED.html_url,
            is_locked = COALESCE(:isLocked, issue.is_locked),
            closed_at = EXCLUDED.closed_at,
            closed_by_id = CASE WHEN date_trunc('second', issue.closed_at) = date_trunc('second', EXCLUDED.closed_at)
                THEN issue.closed_by_id END,
            comments_count = COALESCE(:commentsCount, issue.comments_count),
            last_sync_at = EXCLUDED.last_sync_at,
            updated_at = EXCLUDED.updated_at,
            -- The insert trigger marks and empties the proposed row when its author is erased. The update trigger
            -- then redacts the stored row, its author and URL included, and never clears a stored mark.
            authored_text_erased = EXCLUDED.authored_text_erased,
            author_id = COALESCE(EXCLUDED.author_id, issue.author_id),
            milestone_id = EXCLUDED.milestone_id,
            issue_type_id = COALESCE(EXCLUDED.issue_type_id, issue.issue_type_id),
            parent_issue_id = COALESCE(EXCLUDED.parent_issue_id, issue.parent_issue_id),
            sub_issues_total = COALESCE(EXCLUDED.sub_issues_total, issue.sub_issues_total),
            sub_issues_completed = COALESCE(EXCLUDED.sub_issues_completed, issue.sub_issues_completed),
            -- GitHub just sent this issue, so it is not deleted. An equal version can repair a deletion sweep.
            deleted_at = NULL
        WHERE issue.updated_at IS NULL OR EXCLUDED.updated_at >= issue.updated_at
        """, nativeQuery = true)
    int upsertCore(
            @Param("nativeId") @Nullable Long nativeId,
            @Param("providerId") Long providerId,
            @Param("number") int number,
            @Param("title") String title,
            @Param("body") @Nullable String body,
            @Param("state") String state,
            @Param("stateReason") @Nullable String stateReason,
            @Param("htmlUrl") @Nullable String htmlUrl,
            @Param("isLocked") @Nullable Boolean isLocked,
            @Param("closedAt") @Nullable Instant closedAt,
            @Param("commentsCount") @Nullable Integer commentsCount,
            @Param("lastSyncAt") Instant lastSyncAt,
            @Param("createdAt") @Nullable Instant createdAt,
            @Param("updatedAt") @Nullable Instant updatedAt,
            @Param("authorId") @Nullable Long authorId,
            @Param("repositoryId") Long repositoryId,
            @Param("milestoneId") @Nullable Long milestoneId,
            @Param("issueTypeId") @Nullable Long issueTypeId,
            @Param("parentIssueId") @Nullable Long parentIssueId,
            @Param("subIssuesTotal") @Nullable Integer subIssuesTotal,
            @Param("subIssuesCompleted") @Nullable Integer subIssuesCompleted);
}
