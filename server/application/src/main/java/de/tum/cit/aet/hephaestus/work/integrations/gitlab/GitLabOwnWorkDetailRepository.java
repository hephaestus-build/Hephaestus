package de.tum.cit.aet.hephaestus.work.integrations.gitlab;

import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.AWAITED;
import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.CHANGES;
import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.CHANGE_COLUMNS;
import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.ISSUES;
import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.ISSUE_COLUMNS;
import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.ISSUE_LABELS;
import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.OWN;
import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.REVIEWS;
import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.SHOWN;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRepository.WorkRow;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.AuthorRow;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.CommitRow;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.NoteRow;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.MergeRequest;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * The queries of {@link GitLabOwnWorkDetails}. {@code users} are the developer's users on the server {@code provider},
 * and {@code projects} those that give the developer the features that the query shows.
 */
@Transactional(readOnly = true)
interface GitLabOwnWorkDetailRepository extends Repository<MergeRequest, Long> {
    String WRITTEN_NOTE = """
        SELECT n.native_id,n.body,n.created_at,n.web_url,a.id AS author_id,a.login AS author,a.type AS author_type
        FROM gitlab.note n LEFT JOIN "user" a ON a.id=n.author_id
        """;

    String OWN_CHANGE = "SELECT" + CHANGE_COLUMNS + """
        ,w.description,w.discussions_read_whole,w.discussions_unstored_notes,w.last_sync_at,w.approved,
        w.detailed_merge_status,w.source_branch,w.target_branch,w.head_sha,w.head_pipeline_sha,w.head_pipeline_status,
        w.head_pipeline_observed_at,w.commits,w.changed_files,w.changes_requested,
        merger.id AS merger_id,merger.login AS merger,merger.type AS merger_type
        """ + CHANGES
            + " LEFT JOIN \"user\" merger ON merger.id=w.merge_user_id WHERE" + OWN;

    String RELATED = "SELECT" + ISSUE_COLUMNS + ISSUES + " WHERE ";

    String RELATED_SHOWN = " AND" + SHOWN + " ORDER BY w.iid,w.id LIMIT :limit";

    interface IssueRow extends WorkRow {
        @Nullable
        Boolean getClosedAsDuplicate();

        @Nullable
        String getDescription();

        @Nullable
        Integer getUserNotesCount();

        @Nullable
        String getDiscussionsUnstoredNotes();

        @Nullable
        Integer getChildItemsTotal();

        @Nullable
        Integer getChildItemsClosed();

        @Nullable
        String getMilestone();

        @Nullable
        Instant getDueOn();

        List<String> getLabels();

        int getChildren();

        int getChildrenClosed();
    }

    @NativeQuery("SELECT" + ISSUE_COLUMNS
            + ",w.closed_as_duplicate,w.description,w.user_notes_count,w.discussions_unstored_notes,"
            + "w.child_items_total,w.child_items_closed,m.title AS milestone,m.due_on," + ISSUE_LABELS + """
        ,(SELECT count(*) FROM gitlab.issue c WHERE c.parent_issue_id=w.id AND c.deleted_at IS NULL) AS children
        ,(SELECT count(*) FROM gitlab.issue c WHERE c.parent_issue_id=w.id AND c.deleted_at IS NULL
            AND c.state='closed') AS children_closed
        """ + ISSUES
            + """
        LEFT JOIN gitlab.milestone m ON m.id=w.milestone_id
        WHERE w.id=:issueId AND (w.author_id=ANY(CAST(:users AS bigint[])) OR EXISTS (SELECT 1
            FROM gitlab.issue_assignee mine WHERE mine.issue_id=w.id
            AND mine.user_id=ANY(CAST(:users AS bigint[])))) AND
        """ + SHOWN)
    Optional<IssueRow> findIssue(long workspaceId, long provider, Long[] users, Long[] projects, long issueId);

    @WorkspaceAgnostic("The caller read the issue with the access of the developer")
    @NativeQuery(WRITTEN_NOTE + " WHERE n.issue_id=:issueId ORDER BY n.created_at DESC,n.id DESC LIMIT :limit")
    List<NoteRow> findIssueNotes(long issueId, int limit);

    interface PersonRow {
        long getId();

        @Nullable
        String getLogin();

        @Nullable
        String getType();
    }

    @WorkspaceAgnostic("The caller read the issue with the access of the developer")
    @NativeQuery("""
        SELECT u.id,u.login,u.type FROM gitlab.issue_assignee a JOIN "user" u ON u.id=a.user_id
        WHERE a.issue_id=:issueId ORDER BY u.login
        """)
    List<PersonRow> findAssignees(long issueId);

    // Related work can be in another project, so each relation is read with the access of its own project.
    @NativeQuery(RELATED + "w.id=(SELECT parent_issue_id FROM gitlab.issue WHERE id=:issueId) AND" + SHOWN)
    Optional<WorkRow> findParent(long workspaceId, long provider, Long[] users, Long[] projects, long issueId);

    @NativeQuery(RELATED + "w.parent_issue_id=:issueId" + RELATED_SHOWN)
    List<WorkRow> findChildren(long workspaceId, long provider, Long[] users, Long[] projects, long issueId, int limit);

    @NativeQuery(
            RELATED + "w.id IN (SELECT blocking_issue_id FROM gitlab.issue_blocking WHERE blocked_issue_id=:issueId)"
                    + RELATED_SHOWN)
    List<WorkRow> findBlockers(long workspaceId, long provider, Long[] users, Long[] projects, long issueId, int limit);

    @NativeQuery(
            RELATED + "w.id IN (SELECT blocked_issue_id FROM gitlab.issue_blocking WHERE blocking_issue_id=:issueId)"
                    + RELATED_SHOWN)
    List<WorkRow> findBlocked(long workspaceId, long provider, Long[] users, Long[] projects, long issueId, int limit);

    @NativeQuery(
            "SELECT" + CHANGE_COLUMNS + CHANGES + """
        JOIN gitlab.merge_request_closing_issue closes ON closes.merge_request_id=w.id
        WHERE closes.issue_id=:issueId AND
        """ + SHOWN + " ORDER BY w.created_at DESC,w.id DESC LIMIT :limit")
    List<WorkRow> findClosingChanges(
            long workspaceId, long provider, Long[] users, Long[] projects, long issueId, int limit);

    interface ChangeRow extends WorkRow {
        @Nullable
        String getDescription();

        @Nullable
        Boolean getDiscussionsReadWhole();

        @Nullable
        String getDiscussionsUnstoredNotes();

        @Nullable
        Instant getLastSyncAt();

        @Nullable
        Boolean getApproved();

        @Nullable
        String getDetailedMergeStatus();

        @Nullable
        String getSourceBranch();

        @Nullable
        String getTargetBranch();

        @Nullable
        String getHeadSha();

        @Nullable
        String getHeadPipelineSha();

        @Nullable
        String getHeadPipelineStatus();

        @Nullable
        Instant getHeadPipelineObservedAt();

        @Nullable
        Integer getCommits();

        @Nullable
        Integer getChangedFiles();

        @Nullable
        Boolean getChangesRequested();

        @Nullable
        Long getMergerId();

        @Nullable
        String getMerger();

        @Nullable
        String getMergerType();
    }

    @NativeQuery(OWN_CHANGE + "w.state IN ('opened','locked') AND" + SHOWN
            + " ORDER BY coalesce(w.updated_at,w.created_at) DESC NULLS LAST,w.id DESC LIMIT :limit")
    List<ChangeRow> findOpenChanges(long workspaceId, long provider, Long[] users, Long[] projects, int limit);

    @NativeQuery(OWN_CHANGE + "w.id=:changeId AND" + SHOWN)
    Optional<ChangeRow> findChange(long workspaceId, long provider, Long[] users, Long[] projects, long changeId);

    interface ReviewRow extends AuthorRow {
        String getVerdict();

        boolean getDismissed();

        @Nullable
        Instant getReviewedAt();

        @Nullable
        String getUrl();

        @Nullable
        String getCommitSha();
    }

    /** The standing verdicts come first: a comment that is newer than an approval does not take it back. */
    @WorkspaceAgnostic("The caller read the merge request with the access of the developer")
    @NativeQuery("""
        SELECT review.verdict,review.dismissed,review.reviewed_at,review.url,review.commit_sha,
            u.id AS author_id,u.login AS author,u.type AS author_type FROM
        """ + REVIEWS + """
        LEFT JOIN "user" u ON u.id=review.reviewer_id WHERE review.change_id=:changeId
        ORDER BY review.verdict='COMMENTED' OR review.dismissed,review.reviewed_at DESC NULLS LAST,review.id DESC
        LIMIT :limit
        """)
    List<ReviewRow> findReviews(long changeId, int limit);

    @WorkspaceAgnostic("The caller read the merge request with the access of the developer")
    @NativeQuery(WRITTEN_NOTE + """
        WHERE n.merge_request_id=:changeId AND n.new_path IS NULL AND n.old_path IS NULL
        ORDER BY n.created_at DESC,n.id DESC LIMIT :size OFFSET :skipped
        """)
    List<NoteRow> findChangeNotes(long changeId, int size, long skipped);

    interface ThreadNoteRow extends NoteRow {
        long getThreadId();

        boolean getResolved();

        @Nullable
        String getResolver();

        String getPath();

        @Nullable
        Integer getOldLine();

        @Nullable
        Integer getNewLine();
    }

    @WorkspaceAgnostic("The caller read the merge request with the access of the developer")
    @NativeQuery("""
        SELECT n.native_id,n.body,n.created_at,n.web_url,n.old_line,n.new_line,a.id AS author_id,
            a.login AS author,a.type AS author_type,d.id AS thread_id,coalesce(d.resolved,false) AS resolved,
            resolver.login AS resolver,coalesce(n.new_path,n.old_path) AS path
        FROM gitlab.note n JOIN gitlab.discussion d ON d.id=n.discussion_id
        LEFT JOIN "user" a ON a.id=n.author_id LEFT JOIN "user" resolver ON resolver.id=d.resolved_by_id
        WHERE n.merge_request_id=:changeId AND (n.new_path IS NOT NULL OR n.old_path IS NOT NULL)
        ORDER BY coalesce(d.resolved,false),d.id DESC,n.created_at,n.id LIMIT :size OFFSET :skipped
        """)
    List<ThreadNoteRow> findThreadNotes(long changeId, int size, long skipped);

    interface ClosingIssueRow extends WorkRow {
        @Nullable
        String getDescription();
    }

    @NativeQuery("SELECT" + ISSUE_COLUMNS + ",w.description" + ISSUES + """
        JOIN gitlab.merge_request_closing_issue closes ON closes.issue_id=w.id
        JOIN gitlab.merge_request own ON own.id=closes.merge_request_id
        WHERE own.id=:changeId AND own.author_id=ANY(CAST(:users AS bigint[])) AND own.deleted_at IS NULL
            AND own.project_id=w.project_id
        """ + RELATED_SHOWN)
    List<ClosingIssueRow> findClosingIssues(
            long workspaceId, long provider, Long[] users, Long[] projects, long changeId, int limit);

    @WorkspaceAgnostic("The caller read the merge request with the access of the developer")
    @NativeQuery("""
        SELECT p.path_with_namespace AS project,c.sha,c.message,c.html_url,c.authored_at
        FROM gitlab.merge_request_commit mc JOIN git_commit c ON c.id=mc.commit_id
        JOIN gitlab.project p ON p.id=c.repository_id
        WHERE mc.merge_request_id=:changeId ORDER BY c.authored_at,c.id LIMIT :limit
        """)
    List<CommitRow> findCommits(long changeId, int limit);

    interface FileRow {
        String getFilename();

        String getChangeType();

        int getAdditions();

        int getDeletions();
    }

    @WorkspaceAgnostic("The caller read the merge request with the access of the developer")
    @NativeQuery("""
        SELECT f.filename,f.change_type,f.additions,f.deletions
        FROM gitlab.merge_request_commit mc JOIN git_commit c ON c.id=mc.commit_id
        JOIN commit_file_change f ON f.commit_id=c.id
        WHERE mc.merge_request_id=:changeId ORDER BY c.authored_at,c.id,f.id LIMIT :limit
        """)
    List<FileRow> findFiles(long changeId, int limit);

    interface ContentRow {
        @Nullable
        Instant getReviewersObservedAt();

        List<String> getLabels();

        long getStored();

        long getCaptured();
    }

    @WorkspaceAgnostic("The caller read the merge request with the access of the developer")
    @NativeQuery("""
        SELECT w.reviewers_observed_at,
            ARRAY(SELECT CAST(l.name AS text) FROM gitlab.merge_request_label ml JOIN gitlab.label l ON l.id=ml.label_id
                WHERE ml.merge_request_id=w.id ORDER BY l.name) AS labels,
            (SELECT count(*) FROM gitlab.merge_request_commit mc WHERE mc.merge_request_id=w.id) AS stored,
            (SELECT count(c.git_details_captured_at) FROM gitlab.merge_request_commit mc
                JOIN git_commit c ON c.id=mc.commit_id WHERE mc.merge_request_id=w.id) AS captured
        FROM gitlab.merge_request w WHERE w.id=:changeId AND w.deleted_at IS NULL
        """)
    Optional<ContentRow> findContent(long changeId);

    interface ReviewerRow {
        String getLogin();

        boolean getAwaited();

        @Nullable
        String getState();
    }

    @WorkspaceAgnostic("The caller read the merge request with the access of the developer")
    @NativeQuery("SELECT u.login,r.state," + AWAITED + """
        AS awaited FROM gitlab.reviewer r JOIN "user" u ON u.id=r.user_id
        WHERE r.merge_request_id=:changeId ORDER BY u.login
        """)
    List<ReviewerRow> findReviewers(long changeId);
}
