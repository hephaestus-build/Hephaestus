package de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * Holds queries for the work.scm domain, including monitored-scope reads used by sync.
 * Consumer-specific queries belong in the consuming packages (activity, practices, ...).
 */
@Repository
@WorkspaceAgnostic("SCM mirror rows are shared across workspaces; callers validate the provider or monitored scope")
public interface PullRequestRepository extends JpaRepository<PullRequest, Long> {
    /** Every workspace's pull requests. Only tests call it, to check what sync stored; production code reads by scope. */
    @Override
    @WorkspaceAgnostic("Reads every workspace's mirror rows; only tests call it, to check what sync stored")
    long count();

    /** Provider coverage includes tombstones and erased attribution: those source rows are not missing. */
    @WorkspaceAgnostic("Backfill compares a monitored repository's shared pull request rows with the provider's count")
    @Query(
            value = "SELECT count(*) FROM issue WHERE repository_id=:repositoryId AND issue_type='PULL_REQUEST'",
            nativeQuery = true)
    long countStoredByRepositoryId(@Param("repositoryId") long repositoryId);

    /**
     * An embedded page can discover a pull request after the request started. It cannot settle an earlier request for a
     * new read. Write even a repeated false so an older reader can see that the row changed.
     */
    @WorkspaceAgnostic(
            "Sync and webhooks record coverage on the shared pull request they resolved under a source grant")
    @Modifying
    @Transactional
    @Query(
            value =
                    "UPDATE issue SET discussion_read_whole = :whole WHERE id = :id AND (NOT :whole OR discussion_read_whole IS DISTINCT FROM FALSE)",
            nativeQuery = true)
    void recordDiscussionRead(@Param("id") long id, @Param("whole") boolean whole);

    /** A short-lived comparison within one provider read. An unrelated update can defer completion to the next pass. */
    @WorkspaceAgnostic("Sync checks the version of a shared pull request after selecting its monitored repository")
    @Query(value = "SELECT CAST(xmin AS text) FROM issue WHERE id = :id", nativeQuery = true)
    Optional<String> discussionVersion(@Param("id") long id);

    @Transactional
    @WorkspaceAgnostic("Sync opens pages for a shared pull request under its source grant")
    @Query(value = """
        UPDATE issue SET discussion_read_whole = FALSE WHERE id = :id AND discussion_read_whole IS DISTINCT FROM FALSE
        RETURNING CAST(xmin AS text)
        """, nativeQuery = true)
    Optional<String> startDiscussionPages(@Param("id") long id);

    @WorkspaceAgnostic("Sync settles its shared pull request under the source grant and only on the version it read")
    @Modifying
    @Transactional
    @Query(value = """
        UPDATE issue SET discussion_read_whole = TRUE WHERE id = :id AND CAST(xmin AS text) = :seen
        """, nativeQuery = true)
    int completeDiscussionRead(@Param("id") long id, @Param("seen") String seen);

    @Modifying
    @Transactional
    @Query("""
        UPDATE PullRequest i SET i.discussionReadWhole = :whole WHERE i.id = :id AND
        """ + IssueRepository.MONITORED_DISCUSSION)
    int recordCapturedDiscussionRead(
            @Param("workspaceId") long workspaceId, @Param("id") long id, @Param("whole") boolean whole);

    /**
     * A partial read retains the previous gap unless it finds a more severe one. A whole read writes only if the gap is
     * still the one it saw before reading, so a webhook that recorded a note meanwhile is not cleared.
     */
    @Modifying
    @Transactional
    @Query("""
        UPDATE PullRequest i SET i.discussionReadWhole = :whole,
            i.discussionUnstoredNotes = CASE WHEN :whole = TRUE THEN :unstored
                WHEN i.discussionUnstoredNotes = REFUSED THEN i.discussionUnstoredNotes
                ELSE COALESCE(:unstored, i.discussionUnstoredNotes) END
        WHERE i.id = :id AND (:whole = FALSE OR i.discussionUnstoredNotes IS NOT DISTINCT FROM :seen) AND
        """ + IssueRepository.MONITORED_DISCUSSION)
    int recordMergeRequestDiscussion(
            @Param("workspaceId") long workspaceId,
            @Param("id") long id,
            @Param("whole") boolean whole,
            @Param("unstored") Issue.@Nullable UnstoredNotes unstored,
            @Param("seen") Issue.@Nullable UnstoredNotes seen);

    /** Whether this repository holds a work item without a recorded whole discussion read. */
    @WorkspaceAgnostic("GitHub and GitLab backfill repair jobs inspect the monitored repository's shared discussions")
    @Query(
            "SELECT COUNT(p) > 0 FROM PullRequest p WHERE p.repository.id = :repositoryId AND p.deletedAt IS NULL AND (p.discussionReadWhole = FALSE OR p.discussionReadWhole IS NULL)")
    boolean existsUnfinishedDiscussionRead(@Param("repositoryId") long repositoryId);

    @WorkspaceAgnostic("GitHub backfill reads shared discussions of the monitored repository")
    @Query("""
            SELECT p FROM PullRequest p JOIN FETCH p.repository
            WHERE p.repository.id = :repositoryId AND p.deletedAt IS NULL
                AND p.discussionReadWhole = FALSE AND p.number <= :checkpoint
            ORDER BY p.number DESC
            """)
    List<PullRequest> findPartialDiscussions(
            @Param("repositoryId") long repositoryId, @Param("checkpoint") int checkpoint, Limit limit);

    /** The same, among work this workspace monitors that a sync wrote since {@code since}. */
    @Query("""
            SELECT COUNT(p) > 0 FROM PullRequest p
            WHERE p.repository.id = :repositoryId AND p.deletedAt IS NULL
                AND (p.discussionReadWhole = FALSE OR p.discussionReadWhole IS NULL)
                AND p.lastSyncAt >= :since
                AND EXISTS (
                    SELECT 1 FROM RepositoryToMonitor m
                    WHERE m.workspaceId = :workspaceId AND m.nameWithOwner = p.repository.nameWithOwner
                        AND monitor_covers_repository(m.workspaceId, m.connectionId, m.nativeId, m.providerId, p.repository.nativeId, p.repository.providerId) = true
                )
            """)
    boolean existsUnfinishedDiscussionReadSince(
            @Param("workspaceId") long workspaceId,
            @Param("repositoryId") long repositoryId,
            @Param("since") Instant since);

    /** The numbers of the repository's open pull requests, newest first. */
    @Query("""
        SELECT p.number
        FROM PullRequest p
        WHERE p.repository.id = :repositoryId AND p.state = :state AND p.deletedAt IS NULL
        ORDER BY p.number DESC
        """)
    List<Integer> findNumbersByRepositoryIdAndState(
            @Param("repositoryId") long repositoryId, @Param("state") Issue.State state, Limit limit);

    @WorkspaceAgnostic("Sync and review context load one shared mirror row of a repository they already hold: the"
            + " provider event's, or the reviewed work's, which the review reached through its workspace")
    @Query("""
        SELECT p
        FROM PullRequest p
        LEFT JOIN FETCH p.author
        LEFT JOIN FETCH p.repository
        LEFT JOIN FETCH p.milestone
        WHERE p.repository.id = :repositoryId AND p.number = :number AND p.retired = false
        """)
    Optional<PullRequest> findByRepositoryIdAndNumber(
            @Param("repositoryId") long repositoryId, @Param("number") int number);

    /**
     * The pull request, with its row locked until the transaction ends. A webhook or a sync compares what it read
     * against the stored review requests before it replaces them, so this must be the transaction's first read of the
     * pull request: a query hands back an instance the transaction already loaded without reading it again. A
     * concurrent writer then commits before the read, not between the read and the replacement. Once the pull request
     * exists, {@link #upsertCore}'s {@code ON CONFLICT DO UPDATE} takes the same lock, so a writer that finds nothing
     * here still compares under it. The wait is at most one sync transaction: a page of pull requests on GitHub, one
     * merge request on GitLab.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query(
            "SELECT p FROM PullRequest p WHERE p.repository.id = :repositoryId AND p.number = :number AND p.retired = false")
    Optional<PullRequest> findForUpdateByRepositoryIdAndNumber(
            @Param("repositoryId") long repositoryId, @Param("number") int number);

    /**
     * Takes the lock {@link #findForUpdateByRepositoryIdAndNumber} and {@link #upsertCore} take, without loading the
     * entity, so the transaction's next read of the pull request sees what the last writer committed.
     */
    @Query(value = "SELECT i.id FROM issue i WHERE i.id = :id FOR NO KEY UPDATE", nativeQuery = true)
    Optional<Long> lockById(@Param("id") long id);

    record ReviewRepository(
            @Nullable Long id,
            @Nullable Long providerId,
            @Nullable String path) {}

    /** A removed pull request and a live request without a repository have different capture outcomes. */
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository$ReviewRepository(
            r.id, r.providerId, r.nameWithOwner)
        FROM PullRequest p LEFT JOIN p.repository r
        WHERE p.id = :id AND p.deletedAt IS NULL
        """)
    Optional<ReviewRepository> findReviewRepository(@Param("id") long id);

    /** Pull request by id with repository eagerly fetched, for passing across transaction boundaries (e.g. logging nameWithOwner). */
    @Query("""
        SELECT p FROM PullRequest p
        LEFT JOIN FETCH p.repository
        WHERE p.id = :id
        """)
    Optional<PullRequest> findByIdWithRepository(@Param("id") Long id);

    @Query("""
        SELECT p FROM PullRequest p
        LEFT JOIN FETCH p.author
        LEFT JOIN FETCH p.repository r
        WHERE p.id = :id
        """)
    Optional<PullRequest> findByIdWithAuthorAndRepository(@Param("id") Long id);

    List<PullRequest> findAllByRepository_Id(Long repositoryId);

    /** The pull requests of a repository in {@code state} that hold check runs read for some head. */
    List<PullRequest> findAllByRepository_IdAndStateAndHeadCheckRunsIsNotNull(Long repositoryId, Issue.State state);

    /**
     * The provider's closing candidates for the pull request, with their labels, in number order:
     * the rows of {@code pull_request_closing_issue} for one pull request whose issue belongs to the
     * pull request's own repository. A review names a candidate by its bare number, which only this
     * repository's issue can own.
     */
    @Query(
            "SELECT DISTINCT i FROM PullRequest p JOIN p.closingIssues i LEFT JOIN FETCH i.labels WHERE p.id = :id AND i.repository = p.repository ORDER BY i.number")
    List<Issue> findClosingIssuesById(@Param("id") Long id);

    /** Every issue that the pull request closes, also in another repository, with its labels. */
    @WorkspaceAgnostic("Reads the native SCM mirror rows linked to an indexed pull request after its authorization")
    @Query("SELECT DISTINCT i FROM PullRequest p JOIN p.closingIssues i LEFT JOIN FETCH i.labels WHERE p.id = :id")
    List<Issue> findAllClosingIssuesById(@Param("id") long id);

    /** How many rows {@link #findClosingIssuesById} would return, without loading them. */
    @Query("SELECT COUNT(i) FROM PullRequest p JOIN p.closingIssues i WHERE p.id = :id AND i.repository = p.repository")
    long countClosingIssuesById(@Param("id") Long id);

    /** The pull requests whose head is {@code headRefOid}: the ones a check on that commit is about. */
    List<PullRequest> findAllByRepository_IdAndHeadRefOid(Long repositoryId, String headRefOid);

    /**
     * {@link #findAllByRepository_IdAndHeadRefOid} with each row locked, in id order, as
     * {@link #findForUpdateByRepositoryIdAndNumber} locks one: for a writer that compares a dated check observation
     * with the stored one.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query(
            "SELECT p FROM PullRequest p WHERE p.repository.id = :repositoryId AND p.headRefOid = :headRefOid AND p.deletedAt IS NULL ORDER BY p.id")
    List<PullRequest> findAllForUpdateByRepositoryIdAndHeadRefOid(
            @Param("repositoryId") long repositoryId, @Param("headRefOid") String headRefOid);

    /**
     * Choose live pull requests with unknown counts. For open or recently closed or merged work, also select
     * missing checks, checks of another head and checks that are pending, failed or canceled.
     * Random order keeps repeated failures from hiding other rows.
     */
    @Query("""
        SELECT p.number FROM PullRequest p
        WHERE p.repository.id = :repositoryId AND p.deletedAt IS NULL
          AND ((p.readWholeAt IS NULL AND p.commits = 0)
            OR ((p.state = OPEN OR p.closedAt >= :since OR p.mergedAt >= :since)
                AND (p.headCheckSha IS NULL OR p.headCheckSha IS DISTINCT FROM p.headRefOid
                  OR p.headCheckState IS NULL OR p.headCheckState IN (PENDING, FAILURE, CANCELLED))))
          AND EXISTS (
              SELECT 1 FROM RepositoryToMonitor m
              WHERE m.workspaceId = :workspaceId AND m.nameWithOwner = p.repository.nameWithOwner
                AND monitor_covers_repository(m.workspaceId, m.connectionId, m.nativeId, m.providerId, p.repository.nativeId, p.repository.providerId) = true
          )
        ORDER BY function('random')
        """)
    List<Integer> findNumbersToReread(
            @Param("workspaceId") long workspaceId,
            @Param("repositoryId") long repositoryId,
            @Param("since") Instant since,
            Limit limit);

    /**
     * SQL for the live pull requests of a repository whose commit list was not read for their present head and target.
     * One with more commits than GitHub lists waits for another head or target. One whose list came incomplete for
     * another reason is named again.
     */
    String UNREAD_COMMITS = """
        FROM issue i LEFT JOIN item work
            ON work.workspace_id = :workspaceId AND work.kind = 'scm.pull_request' AND work.source_id = i.id
        WHERE i.repository_id = :repositoryId AND i.issue_type = 'PULL_REQUEST' AND i.deleted_at IS NULL
          AND i.head_ref_oid IS NOT NULL
          AND i.commits_read_head IS DISTINCT FROM i.head_ref_oid
          AND i.commits_unlisted_head IS DISTINCT FROM i.head_ref_oid
        """;

    /** The items of the pull requests with {@link #UNREAD_COMMITS} that did not change since {@code changedSince}. */
    @Query(
            value = "SELECT work.id " + UNREAD_COMMITS
                    + " AND (i.updated_at >= :changedSince) IS NOT TRUE AND work.id IS NOT NULL",
            nativeQuery = true)
    List<Long> findUnchangedItemsWithUnreadCommits(
            @Param("workspaceId") long workspaceId,
            @Param("repositoryId") long repositoryId,
            @Param("changedSince") Instant changedSince);

    /**
     * The numbers of the pull requests with {@link #UNREAD_COMMITS} that changed since {@code changedSince} or are one
     * of these items, in random order: a run can stop before the last one.
     */
    @Query(
            value =
                    "SELECT i.number " + UNREAD_COMMITS
                            + " AND (i.updated_at >= :changedSince OR work.id = ANY(CAST(:itemIds AS bigint[]))) ORDER BY random()",
            nativeQuery = true)
    List<Integer> findNumbersWithUnreadCommits(
            @Param("workspaceId") long workspaceId,
            @Param("repositoryId") long repositoryId,
            @Param("changedSince") Instant changedSince,
            @Param("itemIds") Long[] itemIds);

    /** SQL for {@link #upsertCore}: the write carries every count of the diff. */
    String EVERY_COUNT = "(CAST(:commits AS integer) IS NOT NULL AND CAST(:additions AS integer) IS NOT NULL"
            + " AND CAST(:deletions AS integer) IS NOT NULL AND CAST(:changedFiles AS integer) IS NOT NULL)";

    /** SQL for {@link #upsertCore}: the write names another head or target. An omitted one is the stored one. */
    String OTHER_DIFF = "((EXCLUDED.head_ref_oid IS NOT NULL"
            + " AND EXCLUDED.head_ref_oid IS DISTINCT FROM issue.head_ref_oid)"
            + " OR (EXCLUDED.base_ref_name IS NOT NULL"
            + " AND EXCLUDED.base_ref_name IS DISTINCT FROM issue.base_ref_name))";

    /** SQL for {@link #upsertCore}: the stored counts are known, and they are those of the diff that is written. */
    String COUNTS_STAND = "((issue.read_whole_at IS NOT NULL OR issue.commits > 0) AND NOT " + OTHER_DIFF + ")";

    /**
     * Atomically inserts or updates a pull request's core fields (race-condition safe).
     * <p>
     * Uses PostgreSQL's ON CONFLICT to handle concurrent inserts on the current rows' unique index
     * (repository_id, issue_type, number). This eliminates the race condition where two threads
     * both pass the findById check and try to insert the same pull request.
     * <p>
     * <b>Note:</b> This only handles scalar fields and FK references. ManyToMany relationships
     * (labels, assignees, requestedReviewers) must be handled separately after calling this method.
     *
     * @param sameItemOnly whether the write leaves a row alone that holds another native ID;
     *     {@code IssueRepository.upsertCore} explains who sets it
     * @return 1 if inserted or updated, 0 when a newer stored version or, with {@code sameItemOnly}, another item
     *     prevents the write
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query(
            value = """
        INSERT INTO issue (
            native_id, provider_id, number, title, body, state, state_reason, html_url, is_locked, native_state, native_state_observed_at,
            closed_at, comments_count, last_sync_at, created_at, updated_at,
            author_id, repository_id, milestone_id,
            merged_at, is_draft, is_merged, commits, additions, deletions, changed_files, read_whole_at,
            review_decision, merge_state_status, mergeable,
            head_ref_name, base_ref_name, head_ref_oid, base_ref_oid, merged_by_id,
            merge_commit_sha,
            issue_type
        )
        VALUES (
            :nativeId, :providerId, :number, :title, :body, :state, :stateReason, :htmlUrl,
            COALESCE(:isLocked, false), :nativeState, CASE WHEN CAST(:nativeState AS text) IS NOT NULL THEN CAST(:lastSyncAt AS timestamptz) END,
            :closedAt, COALESCE(:commentsCount, 0), :lastSyncAt, :createdAt, :updatedAt,
            :authorId, :repositoryId, :milestoneId,
            :mergedAt, :isDraft, :isMerged,
            CASE WHEN\s""" + EVERY_COUNT + """
                THEN CAST(:commits AS integer) ELSE 0 END,
            CASE WHEN\s""" + EVERY_COUNT + """
                THEN CAST(:additions AS integer) ELSE 0 END,
            CASE WHEN\s""" + EVERY_COUNT + """
                THEN CAST(:deletions AS integer) ELSE 0 END,
            CASE WHEN\s""" + EVERY_COUNT + """
                THEN CAST(:changedFiles AS integer) ELSE 0 END,
            CASE WHEN\s""" + EVERY_COUNT
                    + """
                THEN CAST(:lastSyncAt AS timestamp with time zone) END,
            :reviewDecision, :mergeStateStatus, :mergeable,
            :headRefName, :baseRefName, :headRefOid, :baseRefOid, :mergedById,
            :mergeCommitSha,
            'PULL_REQUEST'
        )
        ON CONFLICT (repository_id, issue_type, number) WHERE NOT retired DO UPDATE SET
            title = EXCLUDED.title,
            body = EXCLUDED.body,
            state = EXCLUDED.state,
            native_state = CASE WHEN issue.native_id=EXCLUDED.native_id THEN EXCLUDED.native_state END,
            native_state_observed_at = CASE WHEN issue.native_id=EXCLUDED.native_id THEN EXCLUDED.native_state_observed_at END,
            state_reason = EXCLUDED.state_reason,
            html_url = COALESCE(EXCLUDED.html_url, issue.html_url),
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
            merged_at = EXCLUDED.merged_at,
            is_draft = EXCLUDED.is_draft,
            is_merged = EXCLUDED.is_merged,
            -- The proposed row holds the counts only of a write that carries every one, and zeros otherwise. A partial
            -- write replaces what it carries of counts that stand. Counts that do not stand are unknown.
            commits = CASE WHEN\s""" + COUNTS_STAND + """
                THEN COALESCE(:commits, issue.commits) ELSE EXCLUDED.commits END,
            additions = CASE WHEN\s""" + COUNTS_STAND + """
                THEN COALESCE(:additions, issue.additions) ELSE EXCLUDED.additions END,
            deletions = CASE WHEN\s""" + COUNTS_STAND + """
                THEN COALESCE(:deletions, issue.deletions) ELSE EXCLUDED.deletions END,
            changed_files = CASE WHEN\s""" + COUNTS_STAND + """
                THEN COALESCE(:changedFiles, issue.changed_files) ELSE EXCLUDED.changed_files END,
            read_whole_at = CASE WHEN\s"""
                    + COUNTS_STAND + """
                THEN COALESCE(EXCLUDED.read_whole_at, issue.read_whole_at) ELSE EXCLUDED.read_whole_at END,
            review_decision = COALESCE(EXCLUDED.review_decision, issue.review_decision),
            merge_state_status = COALESCE(EXCLUDED.merge_state_status, issue.merge_state_status),
            mergeable = COALESCE(EXCLUDED.mergeable, issue.mergeable),
            head_ref_name = COALESCE(EXCLUDED.head_ref_name, issue.head_ref_name),
            base_ref_name = COALESCE(EXCLUDED.base_ref_name, issue.base_ref_name),
            head_ref_oid = COALESCE(EXCLUDED.head_ref_oid, issue.head_ref_oid),
            -- A stored base belongs to the stored head and target: a write that names another head or another
            -- target without its own base makes the stored base unknown. An omitted head or target keeps it.
            base_ref_oid = CASE
                WHEN EXCLUDED.base_ref_oid IS NOT NULL THEN EXCLUDED.base_ref_oid
                WHEN\s""" + OTHER_DIFF + """
                THEN NULL
                ELSE issue.base_ref_oid
            END,
            -- The bound merger, not the proposed row: the insert trigger clears an erased merger there, and the stored
            -- merger would then stay. The update trigger clears an erased merger instead.
            merged_by_id = COALESCE(CAST(:mergedById AS bigint), issue.merged_by_id),
            merge_commit_sha = COALESCE(EXCLUDED.merge_commit_sha, issue.merge_commit_sha),
            -- The commit list of a pull request is what its target does not hold.
            commits_read_head = CASE WHEN\s""" + OTHER_DIFF + """
                THEN NULL ELSE issue.commits_read_head END,
            commits_unlisted_head = CASE WHEN\s""" + OTHER_DIFF + """
                THEN NULL ELSE issue.commits_unlisted_head END,
            -- Resurrect: upstream just handed us this PR, so any tombstone on it is wrong. This is
            -- what makes a deletion-sweep tombstone reversible. An incremental sync reads only changed
            -- items. A later deletion sweep shows the others again when its complete listing names them.
            -- Keep this comment free of the apostrophe character: Hibernate reads one as the start of
            -- a quoted range it never finds the end of, and the whole ApplicationContext fails to
            -- start. NativeQueryCommentArchTest enforces this.
            deleted_at = NULL
        WHERE (issue.updated_at IS NULL OR EXCLUDED.updated_at >= issue.updated_at)
            -- A GitLab number can name another item later, so a GitLab write updates only the row of its own item.
            AND issue.provider_id = EXCLUDED.provider_id
            AND (NOT CAST(:sameItemOnly AS boolean) OR issue.native_id = EXCLUDED.native_id)
            AND (issue.updated_at IS DISTINCT FROM EXCLUDED.updated_at OR issue.native_state_observed_at IS NULL
                OR EXCLUDED.last_sync_at >= issue.native_state_observed_at)
        """,
            nativeQuery = true)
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
            @Param("mergedAt") @Nullable Instant mergedAt,
            @Param("isDraft") boolean isDraft,
            @Param("isMerged") boolean isMerged,
            @Param("commits") @Nullable Integer commits,
            @Param("additions") @Nullable Integer additions,
            @Param("deletions") @Nullable Integer deletions,
            @Param("changedFiles") @Nullable Integer changedFiles,
            @Param("reviewDecision") @Nullable String reviewDecision,
            @Param("mergeStateStatus") @Nullable String mergeStateStatus,
            @Param("mergeable") @Nullable Boolean mergeable,
            @Param("headRefName") @Nullable String headRefName,
            @Param("baseRefName") @Nullable String baseRefName,
            @Param("headRefOid") @Nullable String headRefOid,
            @Param("baseRefOid") @Nullable String baseRefOid,
            @Param("mergedById") @Nullable Long mergedById,
            @Param("mergeCommitSha") @Nullable String mergeCommitSha,
            @Param("sameItemOnly") boolean sameItemOnly,
            @Param("nativeState") @Nullable String nativeState);
}
