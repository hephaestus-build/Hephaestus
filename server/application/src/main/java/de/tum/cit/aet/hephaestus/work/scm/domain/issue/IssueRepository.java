package de.tum.cit.aet.hephaestus.work.scm.domain.issue;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.RepositoryItemCountProjection;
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
import org.springframework.modulith.NamedInterface;
import org.springframework.transaction.annotation.Transactional;

/**
 * All queries filter by repository ID, which inherently carries scope
 * through the repository -> workspace relationship chain.
 */
@WorkspaceAgnostic("SCM mirror rows are shared across workspaces; callers validate the provider or monitored scope")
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
    @Override
    @WorkspaceAgnostic("Deletes every workspace's mirror rows; only tests call it, to start from an empty mirror")
    void deleteAll();

    /** The row that holds a provider's issue or pull request id, with the repository it is stored under. */
    @NamedInterface("spi")
    interface Holding {
        long getId();

        long getRepositoryId();
    }

    @WorkspaceAgnostic(
            "Sync finds which repository holds a provider's work; the mirror row is shared by every workspace that monitors it")
    @Query(
            value = "SELECT id, repository_id AS repositoryId FROM issue WHERE provider_id = :providerId"
                    + " AND native_id = :nativeId AND issue_type = :issueType",
            nativeQuery = true)
    Optional<Holding> findHolding(
            @Param("providerId") long providerId,
            @Param("nativeId") long nativeId,
            @Param("issueType") String issueType);

    /** Whether any workspace registered an item of {@code kind} for this row. An item's parent never changes. */
    @WorkspaceAgnostic(
            "Sync must not move a mirror row that any workspace registered as an item, so it checks every workspace; the answer only labels the skip reason")
    @Query(value = "SELECT EXISTS(SELECT 1 FROM item WHERE kind = :kind AND source_id = :issueId)", nativeQuery = true)
    boolean registeredAsItem(@Param("kind") String kind, @Param("issueId") long issueId);

    /**
     * Moves the row with the provider's id to {@code repositoryId} when it is stored under another repository with
     * the same number, that repository has no row of this type for the number yet, and no workspace registered an
     * item for it. A provider never moves an issue or a pull request between repositories under the same id, so such
     * a row was filed under a stale repository name. Its commits stay in the other repository, so its list is read again.
     *
     * @return 1 when the row moved, else 0
     */
    @WorkspaceAgnostic(
            "Sync moves one shared mirror row to the repository the provider reports, and only when no workspace registered it as an item")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query(value = """
        UPDATE issue SET repository_id = :repositoryId, commits_read_head = NULL, commits_unlisted_head = NULL
        WHERE provider_id = :providerId AND native_id = :nativeId AND issue_type = :issueType
          AND number = :number AND repository_id <> :repositoryId
          AND NOT EXISTS (SELECT 1 FROM issue o WHERE o.repository_id = :repositoryId
            AND o.issue_type = :issueType AND o.number = :number)
          AND NOT EXISTS (SELECT 1 FROM item i WHERE i.kind = :itemKind AND i.source_id = issue.id)
        """, nativeQuery = true)
    int moveToRepository(
            @Param("providerId") long providerId,
            @Param("nativeId") long nativeId,
            @Param("issueType") String issueType,
            @Param("number") int number,
            @Param("repositoryId") long repositoryId,
            @Param("itemKind") String itemKind);

    /** The ids of every live issue and pull request of the repository. */
    @Query("SELECT i.id FROM Issue i WHERE i.repository.id = :repositoryId AND i.deletedAt IS NULL")
    List<Long> findLiveNoteParentIds(@Param("repositoryId") long repositoryId);

    @Query("SELECT i FROM Issue i WHERE i.repository.id = :repositoryId AND i.id = :id AND i.deletedAt IS NULL")
    Optional<Issue> findLiveNoteParent(@Param("repositoryId") long repositoryId, @Param("id") long id);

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
        WHERE TYPE(i) = Issue AND i.repository.id = :repositoryId AND i.number = :number AND i.retired = false
        """)
    Optional<Issue> findByRepositoryIdAndNumber(@Param("repositoryId") long repositoryId, @Param("number") int number);

    @WorkspaceAgnostic("Reads the native SCM mirror row of an indexed item; its repository is authorized before use")
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredRevision(
            i.id, CASE WHEN TYPE(i) = PullRequest THEN true ELSE false END, i.repository.id,
            CASE WHEN i.deletedAt IS NULL THEN false ELSE true END,
            TREAT(i AS PullRequest).baseRefOid, TREAT(i AS PullRequest).headRefOid,
            TREAT(i AS PullRequest).headRefName, i.title, i.body)
        FROM Issue i WHERE i.id = :id
        """)
    Optional<StoredRevision> findRevision(@Param("id") long id);

    /**
     * The live issues of a repository with these numbers.
     *
     * @param changes whether a pull request with such a number is also an answer, as where both share one sequence
     */
    @WorkspaceAgnostic("The reader holds the change of its workspace that names these numbers, and checks each answer")
    @Query("""
        SELECT i
        FROM Issue i
        LEFT JOIN FETCH i.author
        LEFT JOIN FETCH i.labels
        WHERE i.repository.id = :repositoryId AND i.number IN :numbers AND i.retired = false
          AND (:changes = true OR TYPE(i) = Issue)
        """)
    List<Issue> findAllByRepositoryIdAndNumberIn(
            @Param("repositoryId") long repositoryId,
            @Param("numbers") Collection<Integer> numbers,
            @Param("changes") boolean changes);

    /**
     * Locks the issue without loading it, so a compare with its stored state and the write after it are atomic. The
     * caller then reads it through {@link #findByRepositoryIdAndNumber}, which fetches what the compare needs.
     */
    @WorkspaceAgnostic("Sync locks one shared mirror row of a repository taken from the provider event")
    @Query(
            value = "SELECT id FROM issue WHERE repository_id = :repositoryId AND number = :number"
                    + " AND issue_type = 'ISSUE' AND NOT retired FOR NO KEY UPDATE",
            nativeQuery = true)
    Optional<Long> lockByRepositoryIdAndNumber(@Param("repositoryId") long repositoryId, @Param("number") int number);

    @Query("SELECT i FROM Issue i WHERE TYPE(i) = Issue AND i.providerId = :providerId AND i.nativeId IN :nativeIds")
    List<Issue> findAllIssuesByProviderIdAndNativeIdIn(
            @Param("providerId") Long providerId, @Param("nativeIds") Collection<Long> nativeIds);

    /**
     * How many issues name {@code parentIssueId} as their parent, and how many of those are closed, as one
     * {@code [total, completed]} row: the rollup a provider that syncs only the parent link never supplies.
     * {@code TYPE(i) = Issue} keeps a pull request out of the count even if one ever carried a parent.
     */
    @Query(
            "SELECT COUNT(i) AS total, COALESCE(SUM(CASE WHEN i.state = :closed THEN 1 ELSE 0 END), 0) AS completed FROM Issue i WHERE TYPE(i) = Issue AND i.parentIssue.id = :parentIssueId AND i.deletedAt IS NULL")
    ChildRollup countChildrenByParentIssueId(
            @Param("parentIssueId") long parentIssueId, @Param("closed") Issue.State closed);

    /** Whether the stored children of the issue give these counts. Without stored children, nothing is known. */
    default boolean storedChildrenCount(long parentIssueId, int total, int completed) {
        var children = countChildrenByParentIssueId(parentIssueId, Issue.State.CLOSED);
        return children.getTotal() > 0 && children.getTotal() == total && children.getCompleted() == completed;
    }

    interface ChildRollup {
        long getTotal();

        long getCompleted();
    }

    // A mirror id alone does not grant access. Check the path, native id and connected provider again at the write.
    String MONITORED_DISCUSSION = """
        i.deletedAt IS NULL AND EXISTS (
            SELECT 1 FROM Repository r, RepositoryToMonitor m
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
        WHERE TYPE(i) = Issue AND i.id = :id AND i.commentsCount IS NULL AND
        """ + MONITORED_DISCUSSION)
    int supplyCommentCount(@Param("workspaceId") long workspaceId, @Param("id") long id, @Param("count") int count);

    /**
     * Store the provider total, including notes that are absent from the mirror, only after the last page. The count and
     * the gap must still be the ones the read saw before it began, so a concurrent webhook is not overwritten.
     */
    @Modifying
    @Transactional
    @Query("""
        UPDATE Issue i SET i.commentsCount = :count, i.discussionUnstoredNotes = :unstored
        WHERE TYPE(i) = Issue AND i.id = :id AND i.commentsCount IS NOT DISTINCT FROM :previous
            AND i.discussionUnstoredNotes IS NOT DISTINCT FROM :seen AND
        """ + MONITORED_DISCUSSION)
    int recordIssueDiscussion(
            @Param("workspaceId") long workspaceId,
            @Param("id") long id,
            @Param("previous") @Nullable Integer previous,
            @Param("count") int count,
            @Param("unstored") Issue.UnstoredNotes unstored,
            @Param("seen") Issue.@Nullable UnstoredNotes seen);

    /** A webhook or partial read can report a gap. Only a whole read can clear it or downgrade a refusal. */
    @Modifying
    @Transactional
    @Query("""
        UPDATE Issue i SET i.discussionUnstoredNotes = :unstored
        WHERE (i.discussionUnstoredNotes IS NULL OR i.discussionUnstoredNotes <> REFUSED)
            AND i.id = :id AND
        """ + MONITORED_DISCUSSION)
    int recordUnstoredNote(
            @Param("workspaceId") long workspaceId,
            @Param("id") long id,
            @Param("unstored") Issue.UnstoredNotes unstored);

    /** The manual backfill repairs counts only within the workspace's monitored provider scope. */
    @Query("""
        SELECT (COUNT(i) > 0) FROM Issue i
        WHERE TYPE(i) = Issue AND i.repository.id = :repositoryId
            AND i.deletedAt IS NULL AND i.commentsCount IS NULL
            AND EXISTS (
                SELECT 1 FROM RepositoryToMonitor m
                WHERE m.workspaceId = :workspaceId AND m.nameWithOwner = i.repository.nameWithOwner
                    AND monitor_covers_repository(m.workspaceId, m.connectionId, m.nativeId, m.providerId,
                        i.repository.nativeId, i.repository.providerId) = true
            )
        """)
    boolean existsUnknownCommentCount(@Param("workspaceId") long workspaceId, @Param("repositoryId") long repositoryId);

    @Query("SELECT i FROM Issue i LEFT JOIN FETCH i.repository WHERE TYPE(i) = Issue AND i.id = :id")
    Optional<Issue> findByIdWithRepository(@Param("id") long id);

    @Query(
            "SELECT i FROM Issue i LEFT JOIN FETCH i.author LEFT JOIN FETCH i.repository WHERE TYPE(i) = Issue AND i.id = :id")
    Optional<Issue> findByIdWithAuthorAndRepository(@Param("id") long id);

    /**
     * Repository-wide list of pure issues — {@code TYPE(i) = Issue} excludes the {@code PullRequest}
     * subclass rows that share this table under single-table inheritance.
     *
     * <p>Not cosmetic: for GitLab, issue IIDs and merge-request IIDs occupy <em>separate</em>
     * per-project namespaces (issue #5 and MR !5 routinely coexist), so a type-blind list keyed by IID
     * would collide the two — mistaking a merge request for the issue of the same number. Callers here
     * key issues by {@code getNumber()} (the IID) for issue-only concepts (sub-issue parenting,
     * issue-dependency links), so they must never see {@code PullRequest} rows.
     *
     * @param repositoryId the repository ID
     * @return every pure issue of the repository (pull/merge requests excluded)
     */
    @Query("SELECT i FROM Issue i WHERE TYPE(i) = Issue AND i.repository.id = :repositoryId AND i.retired = false")
    List<Issue> findAllIssuesByRepositoryId(@Param("repositoryId") long repositoryId);

    /**
     * Per-repository count of pure issues — {@code TYPE(i) = Issue} excludes the {@code PullRequest}
     * subclass rows that share this table under single-table inheritance.
     *
     * <p>Split from its pull-request counterpart, rather than one combined count, because the combined
     * number is exactly what makes a stalled entity class invisible: issues and pull requests sync on
     * separate code paths, and one of them stopping keeps the sum rising.
     *
     * <p>Batched over a collection of repository ids: the sync-observability read model this backs
     * renders every repository of a connection on one page load, so a per-repository call would be an
     * N+1 by construction.
     *
     * <p>Tombstoned rows ({@code deletedAt IS NOT NULL} — deleted upstream, kept only so
     * feedback/observation rows referencing them still resolve) are excluded: this number is the
     * admin's answer to "what is in the mirror", and counting rows that no longer exist upstream is
     * exactly the permanent inflation the deletion sweep exists to remove.
     *
     * @param repositoryIds the repository IDs to count for
     * @return one projection row per repository that has at least one live issue
     */
    @WorkspaceAgnostic(
            "Counts the shared mirror rows of repositories that the caller resolved through the workspace's monitors")
    @Query(
            "SELECT i.repository.id AS repositoryId, COUNT(i) AS itemCount FROM Issue i WHERE TYPE(i) = Issue AND i.deletedAt IS NULL AND i.repository.id IN :repositoryIds GROUP BY i.repository.id")
    List<RepositoryItemCountProjection> countIssuesGroupedByRepositoryIds(
            @Param("repositoryIds") Collection<Long> repositoryIds);

    /** Per-repository count of live pull/merge requests. Counterpart to {@link #countIssuesGroupedByRepositoryIds}. */
    @WorkspaceAgnostic(
            "Counts the shared mirror rows of repositories that the caller resolved through the workspace's monitors")
    @Query(
            "SELECT i.repository.id AS repositoryId, COUNT(i) AS itemCount FROM Issue i WHERE TYPE(i) = PullRequest AND i.deletedAt IS NULL AND i.repository.id IN :repositoryIds GROUP BY i.repository.id")
    List<RepositoryItemCountProjection> countPullRequestsGroupedByRepositoryIds(
            @Param("repositoryIds") Collection<Long> repositoryIds);

    /**
     * The issues of one repository that hold their number, visible and hidden, for a comparison with the provider's
     * complete list. {@code TYPE(i) = Issue} keeps pull requests out: they have a list of their own.
     *
     * <p>Returns no entities, because a repository can hold tens of thousands of issues.
     */
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.work.scm.domain.issue.StoredItem(
            i.number, i.nativeId, i.deletedAt, i.hiddenAsConfidential)
        FROM Issue i WHERE TYPE(i) = Issue AND i.repository.id = :repositoryId AND i.retired = false
        """)
    List<StoredItem> findStoredIssues(@Param("repositoryId") long repositoryId);

    /** The pull or merge requests of one repository. Counterpart to {@link #findStoredIssues}. */
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.work.scm.domain.issue.StoredItem(
            i.number, i.nativeId, i.deletedAt, i.hiddenAsConfidential)
        FROM Issue i WHERE TYPE(i) = PullRequest AND i.repository.id = :repositoryId AND i.retired = false
        """)
    List<StoredItem> findStoredPullRequests(@Param("repositoryId") long repositoryId);

    /** The issues of {@link #findStoredIssues} with what their tool is asked for a proof of the deletion. */
    @Query(
            "SELECT new de.tum.cit.aet.hephaestus.work.scm.domain.issue.StoredIssue(i.id, i.nativeId, i.number, author.nativeId, kind.name, i.lastSyncAt) FROM Issue i LEFT JOIN i.author author LEFT JOIN i.issueType kind WHERE TYPE(i) = Issue AND i.retired = false AND i.repository.id = :repositoryId")
    List<StoredIssue> findIssuesToProve(@Param("repositoryId") long repositoryId);

    /** Counterpart to {@link #findIssuesToProve} for pull requests and merge requests. */
    @Query(
            "SELECT new de.tum.cit.aet.hephaestus.work.scm.domain.issue.StoredIssue(i.id, i.nativeId, i.number, author.nativeId, kind.name, i.lastSyncAt) FROM Issue i LEFT JOIN i.author author LEFT JOIN i.issueType kind WHERE TYPE(i) = PullRequest AND i.retired = false AND i.repository.id = :repositoryId")
    List<StoredIssue> findPullRequestsToProve(@Param("repositoryId") long repositoryId);

    /** Removes the issue from the pull requests that close it. */
    @WorkspaceAgnostic("Removes the links to one shared mirror row by its key, in the transaction that deletes the row")
    @Modifying(flushAutomatically = true)
    @Query(value = "DELETE FROM pull_request_closing_issue WHERE issue_id = :issueId", nativeQuery = true)
    void deleteClosingLinks(@Param("issueId") long issueId);

    /**
     * Tombstones the given <em>issue</em> numbers of one repository in a single statement.
     *
     * <p>{@code TYPE(i) = Issue} excludes the {@code PullRequest} subclass rows sharing this table
     * under single-table inheritance. Not cosmetic: for GitLab, issue and merge-request IIDs occupy
     * <em>separate</em> per-project namespaces (issue #5 and MR !5 coexist), so a type-blind UPDATE
     * keyed only on {@code (repository.id, number)} would tombstone a live merge request whenever an
     * issue of the same number is swept — hiding it from counts, conversation and review until the next
     * reconciliation upsert revives it.
     *
     * <p>{@code deletedAt IS NULL} in the predicate makes this idempotent and preserves the
     * <em>first</em> observation time: a re-sweep of an already-tombstoned row must not push its
     * timestamp forward, or a future hard-delete retention window would never elapse.
     *
     * @return the number of rows newly tombstoned
     */
    @WorkspaceAgnostic("Sync and the deletion sweep mark the shared mirror rows of one repository as deleted")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query(
            "UPDATE Issue i SET i.deletedAt = :deletedAt WHERE TYPE(i) = Issue AND i.repository.id = :repositoryId AND i.number IN :numbers AND i.deletedAt IS NULL")
    int tombstoneIssuesByRepositoryIdAndNumbers(
            @Param("repositoryId") Long repositoryId,
            @Param("numbers") Collection<Integer> numbers,
            @Param("deletedAt") Instant deletedAt);

    /**
     * Tombstones the issue at {@code number}, which became confidential, only while it is the item {@code nativeId}: a
     * read of one item never removes another item that GitLab created at the same number. The row takes the version
     * {@code updatedAt} if it is newer, so that {@link #upsertCore} refuses an older public version.
     *
     * @return the number of rows hidden or advanced to a newer confidential version
     */
    @WorkspaceAgnostic("A confidential issue hook or read marks the shared mirror row of its own issue as deleted")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query("""
        UPDATE Issue i SET i.deletedAt = COALESCE(i.deletedAt, :deletedAt), i.hiddenAsConfidential = true,
            i.updatedAt = COALESCE(:updatedAt, i.updatedAt)
        WHERE TYPE(i) = Issue AND i.repository.id = :repositoryId AND i.number = :number
            AND i.retired = false AND i.providerId = :providerId AND i.nativeId = :nativeId
            AND (i.updatedAt IS NULL OR COALESCE(:updatedAt, i.updatedAt) >= i.updatedAt)
            AND (i.hiddenAsConfidential = false OR i.updatedAt < :updatedAt
                OR (i.updatedAt IS NULL AND CAST(:updatedAt AS Instant) IS NOT NULL))
        """)
    int tombstoneConfidentialIssue(
            @Param("repositoryId") long repositoryId,
            @Param("number") int number,
            @Param("providerId") long providerId,
            @Param("nativeId") long nativeId,
            @Param("updatedAt") @Nullable Instant updatedAt,
            @Param("deletedAt") Instant deletedAt);

    /**
     * Tombstones the given <em>pull-request / merge-request</em> numbers of one repository in a single
     * statement. Counterpart to {@link #tombstoneIssuesByRepositoryIdAndNumbers}; {@code TYPE(i) =
     * PullRequest} keeps the pure-issue rows out of the write for the same separate-namespace reason.
     *
     * @return the number of rows newly tombstoned
     */
    @WorkspaceAgnostic("Sync and the deletion sweep mark the shared mirror rows of one repository as deleted")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query(
            "UPDATE Issue i SET i.deletedAt = :deletedAt WHERE TYPE(i) = PullRequest AND i.repository.id = :repositoryId AND i.number IN :numbers AND i.deletedAt IS NULL")
    int tombstonePullRequestsByRepositoryIdAndNumbers(
            @Param("repositoryId") Long repositoryId,
            @Param("numbers") Collection<Integer> numbers,
            @Param("deletedAt") Instant deletedAt);

    /**
     * Shows issues again that a complete list named. It finds them by the provider's ID, because an instance admin can
     * give the number of a deleted issue to a new one. An issue that became confidential, or that something hid while the
     * list was read, stays hidden.
     *
     * @return the number of rows shown again
     */
    @WorkspaceAgnostic("The deletion sweep shows the shared mirror rows of one repository again")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query(
            "UPDATE Issue i SET i.deletedAt = NULL WHERE TYPE(i) = Issue AND i.repository.id = :repositoryId AND i.providerId = :providerId AND i.nativeId IN :nativeIds AND i.deletedAt < :before AND i.retired = false AND i.hiddenAsConfidential = false")
    int showIssues(
            @Param("repositoryId") Long repositoryId,
            @Param("providerId") Long providerId,
            @Param("nativeIds") Collection<Long> nativeIds,
            @Param("before") Instant before);

    /** Counterpart to {@link #showIssues} for pull requests and merge requests. */
    @WorkspaceAgnostic("The deletion sweep shows the shared mirror rows of one repository again")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query(
            "UPDATE Issue i SET i.deletedAt = NULL WHERE TYPE(i) = PullRequest AND i.repository.id = :repositoryId AND i.providerId = :providerId AND i.nativeId IN :nativeIds AND i.deletedAt < :before AND i.retired = false AND i.hiddenAsConfidential = false")
    int showPullRequests(
            @Param("repositoryId") Long repositoryId,
            @Param("providerId") Long providerId,
            @Param("nativeIds") Collection<Long> nativeIds,
            @Param("before") Instant before);

    /**
     * Nullifies milestone references on all issues that reference the given milestone.
     * <p>
     * This is a direct database update that doesn't rely on Hibernate's collection state.
     * MUST be called before deleting a milestone to avoid foreign key constraint violations.
     * <p>
     * Unlike {@code milestone.removeAllIssues()} which operates on the in-memory collection
     * (which may be stale or not fully loaded), this method updates ALL issues in the
     * database that reference the milestone.
     *
     * @param milestoneId the milestone ID to detach from issues
     * @return the number of issues updated
     */
    @WorkspaceAgnostic("Sync clears a deleted milestone from the shared mirror rows that reference it")
    @Modifying
    @Query("UPDATE Issue i SET i.milestone = null WHERE i.milestone.id = :milestoneId")
    int clearMilestoneReferences(@Param("milestoneId") @Nullable Long milestoneId);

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
     * Promotes a stub {@code ISSUE} row to {@code PULL_REQUEST} ahead of the upsert. The
     * {@code COALESCE}s seed PR-specific NOT-NULL primitives so the discriminator flip survives
     * the single-table-inheritance CHECK constraint; {@code upsertCore} overwrites them with
     * real values immediately after. The issue version does not order pull request snapshots,
     * so the promotion clears it before the upsert.
     */
    @WorkspaceAgnostic("Sync corrects the type of one shared mirror row of a repository taken from the provider event")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query(
            value =
                    "UPDATE issue SET issue_type = :newType, updated_at = NULL, is_draft = COALESCE(is_draft, false), is_merged = COALESCE(is_merged, false), commits = COALESCE(commits, 0), additions = COALESCE(additions, 0), deletions = COALESCE(deletions, 0), changed_files = COALESCE(changed_files, 0) WHERE repository_id = :repositoryId AND number = :number AND issue_type = :currentType",
            nativeQuery = true)
    int correctDiscriminator(
            @Param("repositoryId") long repositoryId,
            @Param("number") int number,
            @Param("currentType") String currentType,
            @Param("newType") String newType);

    /**
     * Atomically inserts or updates an issue's core fields (race-condition safe).
     * <p>
     * Uses PostgreSQL's ON CONFLICT to handle concurrent inserts on the current rows' unique index
     * (repository_id, issue_type, number). This eliminates the race condition where two threads
     * both pass the findById check and try to insert the same issue.
     * <p>
     * <b>Note:</b> This only handles scalar fields and FK references. ManyToMany relationships
     * (labels, assignees) must be handled separately after calling this method.
     *
     * @param sameItemOnly whether the write leaves a row alone that holds another native ID. GitLab sets it: an admin
     *     can create an issue at the number of a deleted one, whose row the mirror still holds. GitHub never reuses a
     *     number, and it promotes an issue row to a pull request row under another native ID, so it does not.
     * @return 1 if inserted or updated, 0 when a newer stored version or, with {@code sameItemOnly}, another item
     *     prevents the write
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query(value = """
        INSERT INTO issue (
            native_id, provider_id, number, title, body, state, state_reason, html_url, is_locked, native_state, native_state_observed_at,
            closed_at, comments_count, last_sync_at, created_at, updated_at,
            author_id, repository_id, milestone_id, issue_type_id,
            parent_issue_id, sub_issues_total, sub_issues_completed,
            issue_type
        )
        VALUES (
            :nativeId, :providerId, :number, :title, :body, :state, :stateReason, :htmlUrl,
            COALESCE(:isLocked, false), :nativeState, CASE WHEN CAST(:nativeState AS text) IS NOT NULL THEN CAST(:lastSyncAt AS timestamptz) END,
            :closedAt, :commentsCount, :lastSyncAt, :createdAt, :updatedAt,
            :authorId, :repositoryId, :milestoneId, :issueTypeId,
            :parentIssueId, :subIssuesTotal, :subIssuesCompleted,
            'ISSUE'
        )
        ON CONFLICT (repository_id, issue_type, number) WHERE NOT retired DO UPDATE SET
            title = EXCLUDED.title,
            body = EXCLUDED.body,
            state = EXCLUDED.state,
            native_state = CASE WHEN issue.native_id=EXCLUDED.native_id THEN EXCLUDED.native_state END,
            native_state_observed_at = CASE WHEN issue.native_id=EXCLUDED.native_id THEN EXCLUDED.native_state_observed_at END,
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
            -- An equal version can repair a deletion sweep. Only a newer public version clears confidentiality.
            -- Keep this comment free of the apostrophe character: Hibernate reads one as the start of
            -- a quoted range it never finds the end of, and the whole ApplicationContext fails to
            -- start. NativeQueryCommentArchTest enforces this.
            deleted_at = NULL,
            hidden_as_confidential = false
        WHERE (issue.updated_at IS NULL OR EXCLUDED.updated_at >= issue.updated_at)
            AND (NOT issue.hidden_as_confidential OR (EXCLUDED.updated_at IS NOT NULL
                AND (issue.updated_at IS NULL OR EXCLUDED.updated_at > issue.updated_at)))
            -- A GitLab number can name another item later, so a GitLab write updates only the row of its own item.
            AND issue.provider_id = EXCLUDED.provider_id
            AND (NOT CAST(:sameItemOnly AS boolean) OR issue.native_id = EXCLUDED.native_id)
            AND (issue.updated_at IS DISTINCT FROM EXCLUDED.updated_at OR issue.native_state_observed_at IS NULL
                OR EXCLUDED.last_sync_at >= issue.native_state_observed_at)
        """, nativeQuery = true)
    int upsertCore(
            @Param("nativeId") Long nativeId,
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
            @Param("subIssuesCompleted") @Nullable Integer subIssuesCompleted,
            @Param("sameItemOnly") boolean sameItemOnly,
            @Param("nativeState") @Nullable String nativeState);
}
