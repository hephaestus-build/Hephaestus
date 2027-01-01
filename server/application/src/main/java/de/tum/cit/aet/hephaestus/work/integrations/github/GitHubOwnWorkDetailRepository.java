package de.tum.cit.aet.hephaestus.work.integrations.github;

import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.CHANGES;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.CHANGE_COLUMNS;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.COUNTED;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.ISSUES;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.ISSUE_COLUMNS;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.ISSUE_LABELS;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.MONITORED;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.OWN;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.SHOWN;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.SUBMITTED;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRepository.WorkRow;
import de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.CommentRow;
import de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.CommitRow;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest.PullRequest;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * The queries of {@link GitHubOwnWorkDetails}. {@code users} are the developer's users on the server {@code provider},
 * and {@code repositories} those whose work of other people the developer can read.
 */
@Transactional(readOnly = true)
interface GitHubOwnWorkDetailRepository extends Repository<PullRequest, Long> {
    String WRITTEN_COMMENT = """
        SELECT c.native_id,c.body,c.created_at,c.html_url,a.id AS author_id,a.login AS author,a.type AS author_type
        FROM github.comment c LEFT JOIN "user" a ON a.id=c.author_id
        """;

    String OWN_CHANGE = "SELECT" + CHANGE_COLUMNS + """
        ,w.body,w.discussion_read_whole,w.last_sync_at,w.mergeable,w.merge_state_status,w.review_decision,
        w.base_ref_name,w.head_ref_name,w.head_sha,w.checks_state,w.checks_sha,w.checks_observed_at,w.commits,
        w.changed_files,merger.id AS merger_id,merger.login AS merger,merger.type AS merger_type,
        """ + COUNTED + CHANGES
            + " LEFT JOIN \"user\" merger ON merger.id=w.merged_by_id WHERE" + OWN;

    String RELATED = "SELECT" + ISSUE_COLUMNS + ISSUES + " WHERE ";

    String RELATED_SHOWN = " AND" + SHOWN + " ORDER BY w.number,w.id LIMIT :limit";

    interface IssueRow extends WorkRow {
        @Nullable
        String getStateReason();

        @Nullable
        String getBody();

        @Nullable
        Integer getCommentsCount();

        @Nullable
        Integer getSubIssuesTotal();

        @Nullable
        Integer getSubIssuesCompleted();

        @Nullable
        String getMilestone();

        @Nullable
        Instant getDueOn();

        List<String> getLabels();

        int getChildren();

        int getChildrenClosed();
    }

    @NativeQuery("SELECT" + ISSUE_COLUMNS
            + ",w.state_reason,w.body,w.comments_count,w.sub_issues_total,w.sub_issues_completed,"
            + "m.title AS milestone,m.due_on," + ISSUE_LABELS + """
        ,(SELECT count(*) FROM github.issue c WHERE c.parent_issue_id=w.id AND c.deleted_at IS NULL) AS children
        ,(SELECT count(*) FROM github.issue c WHERE c.parent_issue_id=w.id AND c.deleted_at IS NULL
            AND c.state='CLOSED') AS children_closed
        """ + ISSUES + """
        LEFT JOIN github.milestone m ON m.id=w.milestone_id
        WHERE w.id=:issueId AND (w.author_id=ANY(CAST(:users AS bigint[])) OR EXISTS (SELECT 1
            FROM github.issue_assignee mine WHERE mine.issue_id=w.id
            AND mine.user_id=ANY(CAST(:users AS bigint[])))) AND
        """ + SHOWN)
    Optional<IssueRow> findIssue(long workspaceId, long provider, Long[] users, Long[] repositories, long issueId);

    @WorkspaceAgnostic("The caller read the issue with the access of the developer")
    @NativeQuery(WRITTEN_COMMENT + " WHERE c.issue_id=:issueId ORDER BY c.created_at DESC,c.id DESC LIMIT :limit")
    List<CommentRow> findIssueComments(long issueId, int limit);

    interface PersonRow {
        long getId();

        @Nullable
        String getLogin();

        @Nullable
        String getType();
    }

    @WorkspaceAgnostic("The caller read the issue with the access of the developer")
    @NativeQuery("""
        SELECT u.id,u.login,u.type FROM github.issue_assignee a JOIN "user" u ON u.id=a.user_id
        WHERE a.issue_id=:issueId ORDER BY u.login
        """)
    List<PersonRow> findAssignees(long issueId);

    // Related work can be in another repository, so each relation is read with the access of its own repository.
    @NativeQuery(RELATED + "w.id=(SELECT parent_issue_id FROM github.issue WHERE id=:issueId) AND" + SHOWN)
    Optional<WorkRow> findParent(long workspaceId, long provider, Long[] users, Long[] repositories, long issueId);

    @NativeQuery(RELATED + "w.parent_issue_id=:issueId" + RELATED_SHOWN)
    List<WorkRow> findSubIssues(
            long workspaceId, long provider, Long[] users, Long[] repositories, long issueId, int limit);

    @NativeQuery(
            RELATED + "w.id IN (SELECT blocking_issue_id FROM github.issue_blocking WHERE blocked_issue_id=:issueId)"
                    + RELATED_SHOWN)
    List<WorkRow> findBlockers(
            long workspaceId, long provider, Long[] users, Long[] repositories, long issueId, int limit);

    @NativeQuery(
            RELATED + "w.id IN (SELECT blocked_issue_id FROM github.issue_blocking WHERE blocking_issue_id=:issueId)"
                    + RELATED_SHOWN)
    List<WorkRow> findBlocked(
            long workspaceId, long provider, Long[] users, Long[] repositories, long issueId, int limit);

    @NativeQuery(
            "SELECT" + CHANGE_COLUMNS + CHANGES + """
        JOIN github.pull_request_closing_issue closes ON closes.pull_request_id=w.id
        WHERE closes.issue_id=:issueId AND
        """ + SHOWN + " ORDER BY w.created_at DESC,w.id DESC LIMIT :limit")
    List<WorkRow> findClosingChanges(
            long workspaceId, long provider, Long[] users, Long[] repositories, long issueId, int limit);

    interface ChangeRow extends WorkRow {
        @Nullable
        String getBody();

        @Nullable
        Boolean getDiscussionReadWhole();

        @Nullable
        Instant getLastSyncAt();

        @Nullable
        Boolean getMergeable();

        @Nullable
        String getMergeStateStatus();

        @Nullable
        String getReviewDecision();

        @Nullable
        String getBaseRefName();

        @Nullable
        String getHeadRefName();

        @Nullable
        String getHeadSha();

        @Nullable
        String getChecksState();

        @Nullable
        String getChecksSha();

        @Nullable
        Instant getChecksObservedAt();

        @Nullable
        Integer getCommits();

        @Nullable
        Integer getChangedFiles();

        @Nullable
        Long getMergerId();

        @Nullable
        String getMerger();

        @Nullable
        String getMergerType();

        boolean getCounted();
    }

    @NativeQuery(OWN_CHANGE + "w.state='OPEN' AND" + MONITORED
            + " ORDER BY w.updated_at DESC NULLS LAST,w.id DESC LIMIT :limit")
    List<ChangeRow> findOpenChanges(long workspaceId, long provider, Long[] users, int limit);

    @NativeQuery(OWN_CHANGE + "w.id=:changeId AND" + MONITORED)
    Optional<ChangeRow> findChange(long workspaceId, long provider, Long[] users, long changeId);

    interface ReviewRow extends GitHubOwnWorkRows.AuthorRow {
        String getState();

        @Nullable
        Boolean getIsDismissed();

        @Nullable
        Instant getSubmittedAt();

        @Nullable
        String getHtmlUrl();

        @Nullable
        String getCommitId();

        @Nullable
        String getBody();
    }

    @WorkspaceAgnostic("The caller read the pull request with the access of the developer")
    @NativeQuery("""
        SELECT v.state,v.is_dismissed,v.submitted_at,v.html_url,v.commit_id,v.body,
            a.id AS author_id,a.login AS author,a.type AS author_type
        FROM github.review v LEFT JOIN "user" a ON a.id=v.author_id
        WHERE v.pull_request_id=:changeId AND v.state<>'PENDING'
        ORDER BY v.submitted_at DESC NULLS LAST,v.id DESC LIMIT :limit
        """)
    List<ReviewRow> findReviews(long changeId, int limit);

    @WorkspaceAgnostic("The caller read the pull request with the access of the developer")
    @NativeQuery(WRITTEN_COMMENT + """
        WHERE c.pull_request_id=:changeId ORDER BY c.created_at DESC,c.id DESC LIMIT :size OFFSET :skipped
        """)
    List<CommentRow> findChangeComments(long changeId, int size, long skipped);

    interface ThreadCommentRow extends CommentRow {
        @Nullable
        String getDiffHunk();

        long getThreadId();

        String getState();

        @Nullable
        String getPath();

        @Nullable
        Integer getLine();

        @Nullable
        Boolean getOutdated();

        @Nullable
        String getResolver();
    }

    @WorkspaceAgnostic("The caller read the pull request with the access of the developer")
    @NativeQuery("""
        SELECT c.native_id,c.body,c.created_at,c.html_url,c.diff_hunk,a.id AS author_id,
            a.login AS author,a.type AS author_type,t.id AS thread_id,t.state,t.path,t.line,t.outdated,
            resolver.login AS resolver
        FROM github.review_comment c JOIN github.review_thread t ON t.id=c.thread_id
        LEFT JOIN "user" a ON a.id=c.author_id LEFT JOIN "user" resolver ON resolver.id=t.resolved_by_id
        WHERE c.pull_request_id=:changeId AND
        """ + SUBMITTED + """
        ORDER BY t.state IS DISTINCT FROM 'UNRESOLVED',t.id DESC,c.created_at,c.id LIMIT :size OFFSET :skipped
        """)
    List<ThreadCommentRow> findThreadComments(long changeId, int size, long skipped);

    interface ClosingIssueRow extends WorkRow {
        @Nullable
        String getBody();
    }

    @NativeQuery("SELECT" + ISSUE_COLUMNS + ",w.body" + ISSUES + """
        JOIN github.pull_request_closing_issue closes ON closes.issue_id=w.id
        JOIN github.pull_request own ON own.id=closes.pull_request_id
        WHERE own.id=:changeId AND own.author_id=ANY(CAST(:users AS bigint[])) AND own.deleted_at IS NULL
            AND own.repository_id=w.repository_id
        """ + RELATED_SHOWN)
    List<ClosingIssueRow> findClosingIssues(
            long workspaceId, long provider, Long[] users, Long[] repositories, long changeId, int limit);

    @WorkspaceAgnostic("The caller read the pull request with the access of the developer")
    @NativeQuery("""
        SELECT r.name_with_owner AS repository,c.sha,c.message,c.html_url,c.authored_at
        FROM github.pull_request_commit pc JOIN git_commit c ON c.id=pc.commit_id
        JOIN github.repository r ON r.id=c.repository_id
        WHERE pc.pull_request_id=:changeId ORDER BY c.authored_at,c.id LIMIT :limit
        """)
    List<CommitRow> findCommits(long changeId, int limit);

    interface FileRow {
        String getFilename();

        String getChangeType();

        int getAdditions();

        int getDeletions();
    }

    @WorkspaceAgnostic("The caller read the pull request with the access of the developer")
    @NativeQuery("""
        SELECT f.filename,f.change_type,f.additions,f.deletions
        FROM github.pull_request_commit pc JOIN git_commit c ON c.id=pc.commit_id
        JOIN commit_file_change f ON f.commit_id=c.id
        WHERE pc.pull_request_id=:changeId ORDER BY c.authored_at,c.id,f.id LIMIT :limit
        """)
    List<FileRow> findFiles(long changeId, int limit);

    interface ContentRow {
        @Nullable
        Instant getReviewersObservedAt();

        List<String> getLabels();

        List<String> getTeams();

        long getStored();

        long getCaptured();
    }

    @WorkspaceAgnostic("The caller read the pull request with the access of the developer")
    @NativeQuery("""
        SELECT w.reviewers_observed_at,
            ARRAY(SELECT CAST(l.name AS text) FROM github.pull_request_label pl JOIN github.label l ON l.id=pl.label_id
                WHERE pl.pull_request_id=w.id ORDER BY l.name) AS labels,
            ARRAY(SELECT CAST(t.name AS text) FROM github.requested_team q JOIN github.team t ON t.id=q.team_id
                WHERE q.pull_request_id=w.id ORDER BY t.name) AS teams,
            (SELECT count(*) FROM github.pull_request_commit pc WHERE pc.pull_request_id=w.id) AS stored,
            (SELECT count(c.git_details_captured_at) FROM github.pull_request_commit pc
                JOIN git_commit c ON c.id=pc.commit_id WHERE pc.pull_request_id=w.id) AS captured
        FROM github.pull_request w WHERE w.id=:changeId AND w.deleted_at IS NULL
        """)
    Optional<ContentRow> findContent(long changeId);

    /** GitHub lists only the reviewers it waits for, and gives a request no state. */
    @WorkspaceAgnostic("The caller read the pull request with the access of the developer")
    @NativeQuery("""
        SELECT u.login FROM github.requested_reviewer q JOIN "user" u ON u.id=q.user_id
        WHERE q.pull_request_id=:changeId ORDER BY u.login
        """)
    List<String> findRequestedReviewers(long changeId);
}
