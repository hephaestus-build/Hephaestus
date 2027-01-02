package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredRevision;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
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

    @WorkspaceAgnostic("A sync names issues of the repository whose connection it proved")
    @Query("SELECT i.id FROM Issue i WHERE i.repository.id = :repositoryId AND i.number IN :numbers")
    List<Long> findIdsByNumbers(
            @Param("repositoryId") long repositoryId, @Param("numbers") Collection<Integer> numbers);

    /** The stored issues of one page of a sync. */
    @WorkspaceAgnostic("A sync names issues of the repository whose connection it proved")
    @Query("SELECT i FROM Issue i WHERE i.repository.id = :repositoryId AND i.number IN :numbers")
    List<Issue> findByNumbers(@Param("repositoryId") long repositoryId, @Param("numbers") Collection<Integer> numbers);

    @WorkspaceAgnostic("Reads the row of an indexed item; its repository is authorized before use")
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredRevision(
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

    @Query("SELECT i FROM Issue i WHERE i.serverId = :serverId AND i.nativeId IN :nativeIds")
    List<Issue> findAllIssuesByServerIdAndNativeIdIn(
            @Param("serverId") Long serverId, @Param("nativeIds") Collection<Long> nativeIds);

    /** Count only children imported on the same connection in the authorized repository. */
    @Query(value = """
            SELECT count(*) AS total, count(*) FILTER (WHERE child.state='CLOSED') AS completed
            FROM github.issue p
            JOIN item parent ON parent.server_id=p.server_id AND parent.native_number=p.native_id
                AND parent.kind='github.issue' AND parent.removed_at IS NULL
            JOIN item_relation r ON r.workspace_id=parent.workspace_id AND r.to_item_id=parent.id
                AND r.type='parent'
            JOIN item_actor actor ON actor.workspace_id=parent.workspace_id AND actor.item_id=parent.id
                AND actor.connection_id=r.connection_id AND actor.acting
            JOIN item s ON s.workspace_id=r.workspace_id AND s.id=r.from_item_id AND s.kind=parent.kind
                AND s.server_id=parent.server_id AND s.removed_at IS NULL
            JOIN github.issue child ON child.server_id=s.server_id AND child.native_id=s.native_number
                AND child.repository_id=p.repository_id AND child.deleted_at IS NULL
            WHERE parent.workspace_id=:workspaceId AND p.id=:parentId
            """, nativeQuery = true)
    ChildRollup countChildrenByParentIssueId(long parentId, long workspaceId);

    /** Whether the stored children of the issue give these counts. Without stored children, nothing is known. */
    default boolean storedChildrenCount(long workspaceId, long parentIssueId, int total, int completed) {
        var children = countChildrenByParentIssueId(parentIssueId, workspaceId);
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
                AND monitor_covers_repository(m.workspaceId, m.connectionId, m.nativeId, m.serverId, r.nativeId, r.serverId) = true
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
                    AND monitor_covers_repository(m.workspaceId, m.connectionId, m.nativeId, m.serverId,
                        i.repository.nativeId, i.repository.serverId) = true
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
        SELECT new de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.StoredItem(i.number, i.deletedAt)
        FROM Issue i WHERE i.repository.id = :repositoryId
        """)
    List<StoredItem> findStoredIssues(@Param("repositoryId") long repositoryId);

    /** The issues of {@link #findStoredIssues} with what their tool is asked for a proof of the deletion. */
    @WorkspaceAgnostic("Sync reads one shared repository under its source grant")
    @Query(
            "SELECT new de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.StoredIssue(i.id, i.nativeId, i.number, author.nativeId, kind.name, i.lastSyncAt) FROM Issue i LEFT JOIN i.author author LEFT JOIN i.issueType kind WHERE i.repository.id = :repositoryId")
    List<StoredIssue> findIssuesToProve(@Param("repositoryId") long repositoryId);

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
     * Stores the plain columns of an issue in one statement. Its key is the number in the repository, so two writers of
     * the same issue write one row. Labels and assignees are written after it.
     *
     * @return 1 if inserted or updated, 0 when the stored version is newer
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query(value = """
        INSERT INTO github.issue (
            native_id, server_id, number, title, body, state, state_reason, html_url, is_locked,
            closed_at, comments_count, last_sync_at, created_at, updated_at,
            author_id, repository_id, milestone_id, issue_type_id,
            sub_issues_total, sub_issues_completed
        )
        VALUES (
            :nativeId, :serverId, :number, :title, :body, :state, :stateReason, :htmlUrl,
            COALESCE(:isLocked, false),
            :closedAt, :commentsCount, :lastSyncAt, :createdAt, :updatedAt,
            :authorId, :repositoryId, :milestoneId, :issueTypeId,
            :subIssuesTotal, :subIssuesCompleted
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
            sub_issues_total = COALESCE(EXCLUDED.sub_issues_total, issue.sub_issues_total),
            sub_issues_completed = COALESCE(EXCLUDED.sub_issues_completed, issue.sub_issues_completed),
            -- GitHub just sent this issue, so it is not deleted. An equal version can repair a deletion sweep.
            deleted_at = NULL
        WHERE issue.updated_at IS NULL OR EXCLUDED.updated_at >= issue.updated_at
        """, nativeQuery = true)
    int upsertCore(
            @Param("nativeId") @Nullable Long nativeId,
            @Param("serverId") Long serverId,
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
            @Param("subIssuesTotal") @Nullable Integer subIssuesTotal,
            @Param("subIssuesCompleted") @Nullable Integer subIssuesCompleted);
}
