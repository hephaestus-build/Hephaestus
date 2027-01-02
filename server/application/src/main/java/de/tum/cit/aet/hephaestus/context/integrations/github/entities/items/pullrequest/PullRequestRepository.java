package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest.HeadCheckRuns;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredRevision;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.Issue;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.StoredItem;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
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
 * Holds queries for the context.entities.items.scm domain, including monitored-scope reads used by sync.
 * Consumer-specific queries belong in the consuming packages (activity, practices, ...).
 */
@Repository
@WorkspaceAgnostic("SCM mirror rows are shared across workspaces; callers validate the provider or monitored scope")
@Transactional(readOnly = true)
public interface PullRequestRepository extends JpaRepository<PullRequest, Long> {
    /** Every workspace's pull requests. Only tests call it, to check what sync stored; production code reads by scope. */
    @Override
    @WorkspaceAgnostic("Reads every workspace's mirror rows; only tests call it, to check what sync stored")
    long count();

    /** Provider coverage includes tombstones and erased attribution: those source rows are not missing. */
    @WorkspaceAgnostic("Backfill compares a monitored repository's shared pull request rows with the provider's count")
    @Query(value = "SELECT count(*) FROM github.pull_request WHERE repository_id=:repositoryId", nativeQuery = true)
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
                    "UPDATE github.pull_request SET discussion_read_whole = :whole WHERE id = :id AND (NOT :whole OR discussion_read_whole IS DISTINCT FROM FALSE)",
            nativeQuery = true)
    void recordDiscussionRead(@Param("id") long id, @Param("whole") boolean whole);

    @WorkspaceAgnostic("Sync records the shared review list under the source grant that read the pull request")
    @Modifying
    @Transactional
    @Query(value = """
        UPDATE github.pull_request SET reviews_read_whole_at = :started
        WHERE id = :id AND (reviews_read_whole_at IS NULL OR reviews_read_whole_at < :started)
        """, nativeQuery = true)
    void recordReviewsRead(@Param("id") long id, @Param("started") Instant started);

    /** A short-lived comparison within one provider read. An unrelated update can defer completion to the next pass. */
    @WorkspaceAgnostic("Sync checks the version of a shared pull request after selecting its monitored repository")
    @Query(value = "SELECT CAST(xmin AS text) FROM github.pull_request WHERE id = :id", nativeQuery = true)
    Optional<String> discussionVersion(@Param("id") long id);

    @Transactional
    @WorkspaceAgnostic("Sync opens pages for a shared pull request under its source grant")
    @Query(value = """
        UPDATE github.pull_request SET discussion_read_whole = FALSE WHERE id = :id AND discussion_read_whole IS DISTINCT FROM FALSE
        RETURNING CAST(xmin AS text)
        """, nativeQuery = true)
    Optional<String> startDiscussionPages(@Param("id") long id);

    @WorkspaceAgnostic("Sync settles its shared pull request under the source grant and only on the version it read")
    @Modifying
    @Transactional
    @Query(value = """
        UPDATE github.pull_request SET discussion_read_whole = TRUE WHERE id = :id AND CAST(xmin AS text) = :seen
        """, nativeQuery = true)
    int completeDiscussionRead(@Param("id") long id, @Param("seen") String seen);

    @Modifying
    @Transactional
    @Query("""
        UPDATE PullRequest i SET i.discussionReadWhole = :whole WHERE i.id = :id AND
        """ + IssueRepository.MONITORED_DISCUSSION)
    int recordCapturedDiscussionRead(
            @Param("workspaceId") long workspaceId, @Param("id") long id, @Param("whole") boolean whole);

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

    @WorkspaceAgnostic("Sync and review context load one shared mirror row of a repository they already hold: the"
            + " provider event's, or the reviewed work's, which the review reached through its workspace")
    @Query("""
        SELECT p
        FROM PullRequest p
        LEFT JOIN FETCH p.author
        LEFT JOIN FETCH p.repository
        LEFT JOIN FETCH p.milestone
        WHERE p.repository.id = :repositoryId AND p.number = :number
        """)
    Optional<PullRequest> findByRepositoryIdAndNumber(
            @Param("repositoryId") long repositoryId, @Param("number") int number);

    record Numbered(long id, int number) {}

    /** One check of a pull request with the commit that it is about. Without a check, that commit has none. */
    record StoredCheck(
            long pullRequestId,
            String sha,
            boolean complete,
            Instant observedAt,
            boolean awaitingApproval,
            @Nullable StatusCheckRollupContext context) {}

    /** One statement reads the commit and its checks, because a sync can replace both between two statements. */
    String CHECKS = """
        SELECT new de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequestRepository$StoredCheck(
            p.id, p.rollupSha, p.rollupComplete, p.rollupObservedAt, p.rollupAwaitingApproval, c)
        FROM PullRequest p LEFT JOIN p.rollupContexts c
        WHERE p.id IN :ids AND p.rollupSha IS NOT NULL
        """;

    @WorkspaceAgnostic("The provider has already selected the stored pull request for capture")
    @Query(CHECKS + " ORDER BY p.id, INDEX(c)")
    List<StoredCheck> findStoredChecks(@Param("ids") Collection<Long> ids);

    @Query(CHECKS + """
        AND p.deletedAt IS NULL AND NOT p.authoredTextErased
        AND EXISTS (SELECT 1 FROM Item i JOIN ItemConnection copy
          ON copy.id.workspaceId=i.workspaceId AND copy.id.itemId=i.id
          JOIN Item root ON root.workspaceId=i.workspaceId AND root.id=copy.parentItemId
          WHERE i.workspaceId=:workspaceId AND i.sourceTool='GITHUB' AND i.kind=:kind
            AND i.serverId=p.serverId AND i.nativeNumber=p.nativeId AND i.removedAt IS NULL
            AND root.kind=:rootKind AND root.serverId=p.serverId
            AND root.nativeNumber=p.repository.nativeId AND root.removedAt IS NULL)
        ORDER BY p.id, INDEX(c)
        """)
    List<StoredCheck> findWorkspaceChecks(long workspaceId, ItemKind kind, ItemKind rootKind, Collection<Long> ids);

    /** The single runs of a commit of each pull request. It can be an earlier commit than the head. */
    default Map<Long, HeadCheckRuns> findHeadCheckRuns(long workspaceId, Collection<Long> ids) {
        return runs(findWorkspaceChecks(
                workspaceId,
                new ItemKind(ItemKind.GITHUB_PULL_REQUEST),
                new ItemKind(ItemKind.GITHUB_REPOSITORY),
                ids));
    }

    private static Map<Long, HeadCheckRuns> runs(List<StoredCheck> checks) {
        return checks.stream()
                .collect(Collectors.groupingBy(
                        StoredCheck::pullRequestId, Collectors.collectingAndThen(Collectors.toList(), rows -> {
                            var of = rows.getFirst();
                            return PullRequest.headCheckRuns(
                                    of.sha(),
                                    of.complete(),
                                    of.observedAt(),
                                    of.awaitingApproval(),
                                    rows.stream()
                                            .map(StoredCheck::context)
                                            .filter(Objects::nonNull)
                                            .toList());
                        })));
    }

    default Optional<HeadCheckRuns> findHeadCheckRuns(long id) {
        return Optional.ofNullable(runs(findStoredChecks(List.of(id))).get(id));
    }

    default Optional<HeadCheckRuns> findHeadCheckRuns(long workspaceId, long id) {
        return Optional.ofNullable(findHeadCheckRuns(workspaceId, List.of(id)).get(id));
    }

    /** The pull requests with these numbers that GitHub still has. */
    @WorkspaceAgnostic("The reader holds the change of its workspace that names these numbers, and checks each answer")
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequestRepository$Numbered(p.id, p.number)
        FROM PullRequest p
        WHERE p.repository.id = :repositoryId AND p.number IN :numbers AND p.deletedAt IS NULL
        """)
    List<Numbered> findNumbered(
            @Param("repositoryId") long repositoryId, @Param("numbers") Collection<Integer> numbers);

    @WorkspaceAgnostic("Reads the row of an indexed item; its repository is authorized before use")
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredRevision(
            p.id, true, p.repository.id, CASE WHEN p.deletedAt IS NULL THEN false ELSE true END,
            p.baseRefOid, p.headRefOid, p.headRefName, p.title, p.body)
        FROM PullRequest p WHERE p.id = :id
        """)
    Optional<StoredRevision> findRevision(@Param("id") long id);

    @WorkspaceAgnostic("Reads the row of an indexed item; its repository is authorized before use")
    @Query("""
        SELECT p FROM PullRequest p
        LEFT JOIN FETCH p.author LEFT JOIN FETCH p.mergedBy JOIN FETCH p.repository LEFT JOIN FETCH p.labels
        LEFT JOIN FETCH p.milestone
        WHERE p.id = :id
        """)
    Optional<PullRequest> findStored(@Param("id") long id);

    /**
     * The pull request, with its row locked until the transaction ends. A webhook or a sync compares what it read
     * against the stored review requests before it replaces them, so this must be the transaction's first read of the
     * pull request: a query hands back an instance the transaction already loaded without reading it again. A
     * concurrent writer then commits before the read, not between the read and the replacement. Once the pull request
     * exists, {@link #upsertCore}'s {@code ON CONFLICT DO UPDATE} takes the same lock, so a writer that finds nothing
     * here still compares under it. The wait is at most one sync transaction: a page of pull requests on GitHub, one
     * merge request on GitLab.
     */
    @WorkspaceAgnostic("Sync reads one shared repository under its source grant")
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM PullRequest p WHERE p.repository.id = :repositoryId AND p.number = :number")
    Optional<PullRequest> findForUpdateByRepositoryIdAndNumber(
            @Param("repositoryId") long repositoryId, @Param("number") int number);

    /**
     * Takes the lock {@link #findForUpdateByRepositoryIdAndNumber} and {@link #upsertCore} take, without loading the
     * entity, so the transaction's next read of the pull request sees what the last writer committed.
     */
    @Query(value = "SELECT i.id FROM github.pull_request i WHERE i.id = :id FOR NO KEY UPDATE", nativeQuery = true)
    Optional<Long> lockById(@Param("id") long id);

    /** Pull request by id with repository eagerly fetched, for passing across transaction boundaries (e.g. logging nameWithOwner). */
    @Query("""
        SELECT p FROM PullRequest p
        LEFT JOIN FETCH p.repository
        WHERE p.id = :id
        """)
    Optional<PullRequest> findByIdWithRepository(@Param("id") Long id);

    /** The heads of open pull requests whose stored checks had not all ended at the last read, after {@code since}. */
    @WorkspaceAgnostic("Sync reads one shared repository under its source grant")
    @Query("""
        SELECT DISTINCT p.headRefOid FROM PullRequest p
        WHERE p.repository.id = :repositoryId
            AND p.state = de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubWork$State.OPEN
            AND p.rollupSha = p.headRefOid AND p.rollupObservedAt > :since
            AND (p.rollupComplete = false OR p.rollupContexts IS EMPTY)
        """)
    List<String> findOpenHeadsWithUnfinishedChecks(
            @Param("repositoryId") long repositoryId, @Param("since") Instant since);

    /** The pull requests whose head is {@code headRefOid}: the ones a check on that commit is about. */
    @WorkspaceAgnostic("Sync reads one shared repository under its source grant")
    List<PullRequest> findAllByRepository_IdAndHeadRefOid(Long repositoryId, String headRefOid);

    /**
     * {@link #findAllByRepository_IdAndHeadRefOid} with each row locked, in id order, as
     * {@link #findForUpdateByRepositoryIdAndNumber} locks one: for a writer that compares a dated check observation
     * with the stored one.
     */
    @WorkspaceAgnostic("Sync reads one shared repository under its source grant")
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
              SELECT 1 FROM ConnectedRepository m
              WHERE m.workspaceId = :workspaceId AND m.nameWithOwner = p.repository.nameWithOwner
                AND monitor_covers_repository(m.workspaceId, m.connectionId, m.nativeId, m.serverId, p.repository.nativeId, p.repository.serverId) = true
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
        FROM github.pull_request i LEFT JOIN item work
            ON work.workspace_id = :workspaceId AND work.kind='github.pull_request' AND work.server_id=i.server_id
            AND work.native_number=i.native_id AND work.removed_at IS NULL
        WHERE i.repository_id = :repositoryId AND i.deleted_at IS NULL
          AND i.head_sha IS NOT NULL
          AND i.commits_read_head IS DISTINCT FROM i.head_sha
          AND i.commits_unlisted_head IS DISTINCT FROM i.head_sha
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
    String OTHER_DIFF = "((EXCLUDED.head_sha IS NOT NULL"
            + " AND EXCLUDED.head_sha IS DISTINCT FROM pull_request.head_sha)"
            + " OR (EXCLUDED.base_ref_name IS NOT NULL"
            + " AND EXCLUDED.base_ref_name IS DISTINCT FROM pull_request.base_ref_name))";

    /** SQL for {@link #upsertCore}: the stored counts are known, and they are those of the diff that is written. */
    String COUNTS_STAND =
            "((pull_request.read_whole_at IS NOT NULL OR pull_request.commits > 0) AND NOT " + OTHER_DIFF + ")";

    /**
     * Stores the plain columns of a pull request in one statement. Its key is the number in the repository, so two
     * writers of the same pull request write one row. Labels, assignees and review requests are written after it.
     *
     * @return 1 if inserted or updated, 0 when the stored version is newer
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query(
            value = """
        INSERT INTO github.pull_request (
            native_id, server_id, number, title, body, state, html_url, is_locked,
            closed_at, comments_count, last_sync_at, created_at, updated_at,
            author_id, repository_id, milestone_id,
            merged_at, draft, merged, commits, additions, deletions, changed_files, read_whole_at,
            review_decision, merge_state_status, mergeable,
            head_ref_name, base_ref_name, head_sha, base_sha, merged_by_id,
            merge_commit_sha
        )
        VALUES (
            :nativeId, :serverId, :number, :title, :body, :state, :htmlUrl,
            COALESCE(:isLocked, false),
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
            :mergeCommitSha
        )
        ON CONFLICT (repository_id, number) DO UPDATE SET
            -- A row that a list of numbers stored first gets the id of GitHub here.
            native_id = COALESCE(EXCLUDED.native_id, pull_request.native_id),
            title = EXCLUDED.title,
            body = EXCLUDED.body,
            state = EXCLUDED.state,
            html_url = COALESCE(EXCLUDED.html_url, pull_request.html_url),
            is_locked = COALESCE(:isLocked, pull_request.is_locked),
            closed_at = EXCLUDED.closed_at,
            closed_by_id = CASE WHEN date_trunc('second', pull_request.closed_at) = date_trunc('second', EXCLUDED.closed_at)
                THEN pull_request.closed_by_id END,
            comments_count = COALESCE(:commentsCount, pull_request.comments_count),
            last_sync_at = EXCLUDED.last_sync_at,
            updated_at = EXCLUDED.updated_at,
            -- The insert trigger marks and empties the proposed row when its author is erased. The update trigger
            -- then redacts the stored row, its author and URL included, and never clears a stored mark.
            authored_text_erased = EXCLUDED.authored_text_erased,
            author_id = COALESCE(EXCLUDED.author_id, pull_request.author_id),
            milestone_id = EXCLUDED.milestone_id,
            merged_at = EXCLUDED.merged_at,
            draft = COALESCE(EXCLUDED.draft, pull_request.draft),
            merged = EXCLUDED.merged,
            -- The proposed row holds the counts only of a write that carries every one, and zeros otherwise. A partial
            -- write replaces what it carries of counts that stand. Counts that do not stand are unknown.
            commits = CASE WHEN\s""" + COUNTS_STAND + """
                THEN COALESCE(:commits, pull_request.commits) ELSE EXCLUDED.commits END,
            additions = CASE WHEN\s""" + COUNTS_STAND + """
                THEN COALESCE(:additions, pull_request.additions) ELSE EXCLUDED.additions END,
            deletions = CASE WHEN\s""" + COUNTS_STAND + """
                THEN COALESCE(:deletions, pull_request.deletions) ELSE EXCLUDED.deletions END,
            changed_files = CASE WHEN\s""" + COUNTS_STAND + """
                THEN COALESCE(:changedFiles, pull_request.changed_files) ELSE EXCLUDED.changed_files END,
            read_whole_at = CASE WHEN\s"""
                    + COUNTS_STAND + """
                THEN COALESCE(EXCLUDED.read_whole_at, pull_request.read_whole_at) ELSE EXCLUDED.read_whole_at END,
            review_decision = COALESCE(EXCLUDED.review_decision, pull_request.review_decision),
            merge_state_status = COALESCE(EXCLUDED.merge_state_status, pull_request.merge_state_status),
            mergeable = COALESCE(EXCLUDED.mergeable, pull_request.mergeable),
            head_ref_name = COALESCE(EXCLUDED.head_ref_name, pull_request.head_ref_name),
            base_ref_name = COALESCE(EXCLUDED.base_ref_name, pull_request.base_ref_name),
            head_sha = COALESCE(EXCLUDED.head_sha, pull_request.head_sha),
            -- A stored base belongs to the stored head and target: a write that names another head or another
            -- target without its own base makes the stored base unknown. An omitted head or target keeps it.
            base_sha = CASE
                WHEN EXCLUDED.base_sha IS NOT NULL THEN EXCLUDED.base_sha
                WHEN\s""" + OTHER_DIFF + """
                THEN NULL
                ELSE pull_request.base_sha
            END,
            -- The bound merger, not the proposed row: the insert trigger clears an erased merger there, and the stored
            -- merger would then stay. The update trigger clears an erased merger instead.
            merged_by_id = COALESCE(CAST(:mergedById AS bigint), pull_request.merged_by_id),
            merge_commit_sha = COALESCE(EXCLUDED.merge_commit_sha, pull_request.merge_commit_sha),
            -- The commit list of a pull request is what its target does not hold.
            commits_read_head = CASE WHEN\s""" + OTHER_DIFF + """
                THEN NULL ELSE pull_request.commits_read_head END,
            commits_unlisted_head = CASE WHEN\s""" + OTHER_DIFF + """
                THEN NULL ELSE pull_request.commits_unlisted_head END,
            -- Resurrect: upstream just handed us this PR, so any tombstone on it is wrong. This is
            -- what makes a deletion-sweep tombstone reversible. An incremental sync reads only changed
            -- items. A later deletion sweep shows the others again when its complete listing names them.
            -- Keep this comment free of the apostrophe character: Hibernate reads one as the start of
            -- a quoted range it never finds the end of, and the whole ApplicationContext fails to
            -- start. NativeQueryCommentArchTest enforces this.
            deleted_at = NULL
        WHERE pull_request.updated_at IS NULL OR EXCLUDED.updated_at >= pull_request.updated_at
        """,
            nativeQuery = true)
    int upsertCore(
            @Param("nativeId") @Nullable Long nativeId,
            @Param("serverId") Long serverId,
            @Param("number") int number,
            @Param("title") String title,
            @Param("body") @Nullable String body,
            @Param("state") String state,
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
            @Param("isDraft") @Nullable Boolean isDraft,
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
            @Param("mergeCommitSha") @Nullable String mergeCommitSha);

    /** The pull requests of one repository. Counterpart to {@link IssueRepository#findStoredIssues}. */
    @WorkspaceAgnostic("Sync reads one shared repository under its source grant")
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.StoredItem(i.number, i.deletedAt)
        FROM PullRequest i WHERE i.repository.id = :repositoryId
        """)
    List<StoredItem> findStoredPullRequests(@Param("repositoryId") long repositoryId);

    /**
     * Tombstones the given <em>pull-request / merge-request</em> numbers of one repository in a single
     * statement. Counterpart to {@link IssueRepository#tombstoneIssuesByRepositoryIdAndNumbers}; {@code TYPE(i) =
     * PullRequest} keeps the pure-issue rows out of the write for the same separate-namespace reason.
     *
     * @return the number of rows newly tombstoned
     */
    @WorkspaceAgnostic("Sync and the deletion sweep mark the shared mirror rows of one repository as deleted")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query(
            "UPDATE PullRequest i SET i.deletedAt = :deletedAt WHERE i.repository.id = :repositoryId AND i.number IN :numbers AND i.deletedAt IS NULL")
    int tombstonePullRequestsByRepositoryIdAndNumbers(
            @Param("repositoryId") Long repositoryId,
            @Param("numbers") Collection<Integer> numbers,
            @Param("deletedAt") Instant deletedAt);

    @Query(value = """
            SELECT p.* FROM item i JOIN item_connection c ON c.workspace_id=i.workspace_id AND c.item_id=i.id
            JOIN active_connection a ON a.workspace_id=c.workspace_id AND a.connection_id=c.connection_id
                AND a.server_id=i.server_id AND a.kind='GITHUB'
            JOIN github.pull_request p ON p.server_id=i.server_id AND p.native_id=i.native_number
            WHERE i.workspace_id=:workspaceId AND c.connection_id=:connectionId AND i.id=:itemId
                AND i.kind='github.pull_request' AND i.removed_at IS NULL
                AND p.id=:rowId AND p.head_sha=:head AND p.deleted_at IS NULL AND NOT p.authored_text_erased
            """, nativeQuery = true)
    Optional<PullRequest> findForChecks(long workspaceId, long connectionId, long itemId, long rowId, String head);

    /** As {@link IssueRepository#showIssues}, for pull requests. */
    @WorkspaceAgnostic("The deletion sweep shows the shared mirror rows of one repository again")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query(
            "UPDATE PullRequest i SET i.deletedAt = NULL WHERE i.repository.id = :repositoryId AND i.number IN :numbers AND i.deletedAt < :before")
    int showPullRequests(
            @Param("repositoryId") Long repositoryId,
            @Param("numbers") Collection<Integer> numbers,
            @Param("before") Instant before);

    @Query(value = """
            SELECT i.* FROM item_relation r JOIN item s ON s.workspace_id=r.workspace_id AND s.id=r.from_item_id
            JOIN item t ON t.workspace_id=r.workspace_id AND t.id=r.to_item_id AND t.kind='github.issue'
            JOIN item_connection c ON c.workspace_id=t.workspace_id AND c.item_id=t.id AND c.connection_id=r.connection_id
            JOIN github.issue i ON i.server_id=t.server_id AND i.native_id=t.native_number
            WHERE r.workspace_id=:workspaceId AND r.connection_id=coalesce(:connectionId,public.acting_connection(s.workspace_id,s.id))
                AND r.from_item_id=:itemId AND r.type='closes' AND i.deleted_at IS NULL
            ORDER BY i.repository_id,i.number
            """, nativeQuery = true)
    List<Issue> findClosingIssuesById(long workspaceId, @Nullable Long connectionId, long itemId);

    /** As {@link IssueRepository#findDiscussionTarget}, for a pull request. */
    @Query("""
        SELECT i FROM PullRequest i LEFT JOIN FETCH i.author JOIN FETCH i.repository repo
        WHERE i.id = :id AND
        """ + IssueRepository.MONITORED_DISCUSSION)
    Optional<PullRequest> findDiscussionTarget(@Param("workspaceId") long workspaceId, @Param("id") long id);

    /** Links a stored commit to the pull requests of its repository that have these numbers. A second call adds nothing. */
    @WorkspaceAgnostic("Commit sync resolves the stored commit and its repository before linking mirror rows")
    @Modifying
    @Transactional
    @Query(value = """
        INSERT INTO github.pull_request_commit (commit_id, pull_request_id)
        SELECT :commitId, p.id FROM github.pull_request p
        WHERE p.repository_id = :repositoryId AND p.number IN (:numbers)
        ON CONFLICT DO NOTHING
        """, nativeQuery = true)
    void linkCommit(
            @Param("commitId") long commitId,
            @Param("repositoryId") long repositoryId,
            @Param("numbers") Collection<Integer> numbers);

    /** Links a pull request that is not deleted to the stored commits of its repository with these hashes. */
    @WorkspaceAgnostic("Pull request sync links mirror rows of one repository by its commit hashes")
    @Modifying
    @Transactional
    @Query(value = """
        INSERT INTO github.pull_request_commit (commit_id, pull_request_id)
        SELECT gc.id, p.id FROM git.commit gc JOIN github.pull_request p ON p.repository_id = gc.repository_id
        WHERE p.id = :pullRequestId AND p.deleted_at IS NULL AND gc.sha IN (:shas)
        ON CONFLICT DO NOTHING
        """, nativeQuery = true)
    void linkCommits(@Param("pullRequestId") long pullRequestId, @Param("shas") Collection<String> shas);
}
