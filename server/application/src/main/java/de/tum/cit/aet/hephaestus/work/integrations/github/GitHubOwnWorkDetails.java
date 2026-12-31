package de.tum.cit.aet.hephaestus.work.integrations.github;

import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.CHANGES;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.CHANGE_COLUMNS;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.ISSUES;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.ISSUE_COLUMNS;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.ISSUE_LABELS;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.LATEST;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.MONITORED;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.SHOWN;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.SUBMITTED;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.instant;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.person;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.scoped;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.strings;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.work;

import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.AskedReviewer;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Change;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.ChangeContent;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.ChangedFile;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.ClosingIssue;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.CodeThread;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Comment;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.IssueDetail;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.IssueLimits;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Person;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Reader;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Review;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.ThreadComment;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Work;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** One issue, or one pull request and its discussion, for the developer whose work it is. */
@Component
@RequiredArgsConstructor
class GitHubOwnWorkDetails {
    /** Whether the counts of the pull request {@code w} are GitHub's: a stub has zeros that nobody may state. */
    static final String COUNTED = "(w.read_whole_at IS NOT NULL OR w.commits>0) AS counted";

    private static final String WRITTEN_COMMENT = """
            SELECT c.native_id,c.body,c.created_at,c.html_url,a.id AS author_id,a.login AS author,a.type AS author_type
            FROM github.comment c LEFT JOIN "user" a ON a.id=c.author_id
            """;

    private final JdbcClient jdbc;

    Optional<IssueDetail> issue(long workspaceId, Reader reader, long issueId, IssueLimits limits) {
        return scoped(
                        jdbc.sql("SELECT" + ISSUE_COLUMNS + ",w.state_reason,w.body,w.comments_count,"
                                + "w.sub_issues_total,w.sub_issues_completed,m.title AS milestone,m.due_on,"
                                + ISSUE_LABELS
                                + ",(SELECT count(*) FROM github.issue c WHERE c.parent_issue_id=w.id"
                                + " AND c.deleted_at IS NULL) AS children"
                                + ",(SELECT count(*) FROM github.issue c WHERE c.parent_issue_id=w.id"
                                + " AND c.deleted_at IS NULL AND c.state='CLOSED') AS children_closed" + ISSUES
                                + " LEFT JOIN github.milestone m ON m.id=w.milestone_id"
                                + " WHERE w.id=:issue AND (w.author_id=ANY(:users) OR EXISTS (SELECT 1"
                                + " FROM github.issue_assignee mine WHERE mine.issue_id=w.id"
                                + " AND mine.user_id=ANY(:users))) AND" + SHOWN),
                        workspaceId,
                        reader,
                        Feature.ISSUES)
                .param("issue", issueId)
                .query((rs, row) -> detail(rs, workspaceId, reader, issueId, limits))
                .optional();
    }

    private IssueDetail detail(ResultSet rs, long workspaceId, Reader reader, long issueId, IssueLimits limits)
            throws SQLException {
        List<Comment> latest = jdbc.sql(
                        WRITTEN_COMMENT + " WHERE c.issue_id=:issue ORDER BY c.created_at DESC,c.id DESC LIMIT :limit")
                .param("issue", issueId)
                .param("limit", limits.comments() + 1)
                .query((comment, row) -> GitHubOwnWorkRows.comment(comment))
                .list();
        Integer expected = rs.getObject("comments_count", Integer.class);
        Integer total = rs.getObject("sub_issues_total", Integer.class);
        Integer completed = rs.getObject("sub_issues_completed", Integer.class);
        // The stored children give the count only if none of them is missing.
        if (completed == null && total != null && rs.getInt("children") == total)
            completed = rs.getInt("children_closed");
        int related = limits.related() + 1;
        return new IssueDetail(
                work(rs),
                rs.getString("state_reason"),
                jdbc.sql("SELECT u.id,u.login,u.type FROM github.issue_assignee a JOIN \"user\" u ON u.id=a.user_id"
                                + " WHERE a.issue_id=:issue ORDER BY u.login")
                        .param("issue", issueId)
                        .query((assignee, row) -> assignee(assignee))
                        .list(),
                strings(rs, "labels"),
                rs.getString("milestone"),
                instant(rs, "due_on"),
                rs.getString("body"),
                expected,
                latest,
                expected != null && expected <= latest.size(),
                related(workspaceId, reader, issueId, "w.id=(SELECT parent_issue_id FROM github.issue WHERE id=:of)", 1)
                        .stream()
                        .findFirst()
                        .orElse(null),
                total,
                completed,
                related(workspaceId, reader, issueId, "w.parent_issue_id=:of", related),
                related(
                        workspaceId,
                        reader,
                        issueId,
                        "w.id IN (SELECT blocking_issue_id FROM github.issue_blocking WHERE blocked_issue_id=:of)",
                        related),
                related(
                        workspaceId,
                        reader,
                        issueId,
                        "w.id IN (SELECT blocked_issue_id FROM github.issue_blocking WHERE blocking_issue_id=:of)",
                        related),
                closingChanges(workspaceId, reader, issueId, limits.closingChanges() + 1));
    }

    /** Related work can be in another repository, so each relation is read with the access of its own repository. */
    private List<Work> related(long workspaceId, Reader reader, long issueId, String relation, int limit) {
        return scoped(
                        jdbc.sql("SELECT" + ISSUE_COLUMNS + ISSUES + " WHERE " + relation + " AND" + SHOWN
                                + " ORDER BY w.number,w.id LIMIT :limit"),
                        workspaceId,
                        reader,
                        Feature.ISSUES)
                .param("of", issueId)
                .param("limit", limit)
                .query((rs, row) -> work(rs))
                .list();
    }

    private List<Work> closingChanges(long workspaceId, Reader reader, long issueId, int limit) {
        return scoped(
                        jdbc.sql("SELECT" + CHANGE_COLUMNS + CHANGES
                                + " JOIN github.pull_request_closing_issue closes ON closes.pull_request_id=w.id"
                                + " WHERE closes.issue_id=:issue AND" + SHOWN
                                + " ORDER BY w.created_at DESC,w.id DESC LIMIT :limit"),
                        workspaceId,
                        reader,
                        Feature.CHANGES)
                .param("issue", issueId)
                .param("limit", limit)
                .query((rs, row) -> work(rs))
                .list();
    }

    /** @param changeId one pull request in any state, or null for the open ones */
    List<Change> changes(long workspaceId, Reader reader, @Nullable Long changeId, int limit) {
        var sql = scoped(
                        jdbc.sql("SELECT" + CHANGE_COLUMNS
                                + ",w.body,w.discussion_read_whole,w.last_sync_at,w.mergeable,w.merge_state_status,"
                                + "w.review_decision,w.base_ref_name,w.head_ref_name,w.head_sha,w.checks_state,"
                                + "w.checks_sha,w.checks_observed_at,w.commits,w.changed_files," + COUNTED
                                + ",merger.id AS merger_id,merger.login AS merger,merger.type AS merger_type" + CHANGES
                                + " LEFT JOIN \"user\" merger ON merger.id=w.merged_by_id"
                                + " WHERE w.author_id=ANY(:users) AND "
                                + (changeId == null ? "w.state='OPEN'" : "w.id=:change") + " AND" + MONITORED
                                + (changeId == null
                                        ? " ORDER BY w.updated_at DESC NULLS LAST,w.id DESC LIMIT :limit"
                                        : LATEST)),
                        workspaceId,
                        reader)
                .param("limit", limit);
        return (changeId == null ? sql : sql.param("change", changeId))
                .query((rs, row) -> change(rs))
                .list();
    }

    private static Change change(ResultSet rs) throws SQLException {
        Work work = work(rs);
        String head = rs.getString("head_sha");
        boolean counted = rs.getBoolean("counted");
        return new Change(
                work,
                rs.getString("body"),
                rs.getBoolean("discussion_read_whole"),
                // A comment can store a closed pull request. Its payload has no head and does not tell of a merge.
                (work.merged() || "OPEN".equals(work.state()) || head != null) ? work.merged() : null,
                person(rs, "merger_id", "merger", "merger_type"),
                instant(rs, "last_sync_at"),
                rs.getObject("mergeable", Boolean.class),
                rs.getString("merge_state_status"),
                rs.getString("review_decision"),
                rs.getString("base_ref_name"),
                rs.getString("head_ref_name"),
                head,
                rs.getString("checks_state"),
                rs.getString("checks_sha"),
                instant(rs, "checks_observed_at"),
                counted ? rs.getObject("commits", Integer.class) : null,
                counted ? rs.getObject("changed_files", Integer.class) : null);
    }

    List<Review> reviews(long changeId, int limit) {
        return jdbc.sql("""
                        SELECT v.state,v.is_dismissed,v.submitted_at,v.html_url,v.commit_id,v.body,
                            u.id AS user_id,u.login,u.type
                        FROM github.review v LEFT JOIN "user" u ON u.id=v.author_id
                        WHERE v.pull_request_id=:change AND v.state<>'PENDING'
                        ORDER BY v.submitted_at DESC NULLS LAST,v.id DESC LIMIT :limit
                        """)
                .param("change", changeId)
                .param("limit", limit)
                .query((rs, row) -> new Review(
                        person(rs, "user_id", "login", "type"),
                        Objects.requireNonNull(rs.getString("state")),
                        rs.getBoolean("is_dismissed"),
                        instant(rs, "submitted_at"),
                        rs.getString("html_url"),
                        rs.getString("commit_id"),
                        rs.getString("body")))
                .list();
    }

    List<Comment> comments(long changeId, int page, int size) {
        return jdbc.sql(WRITTEN_COMMENT + " WHERE c.pull_request_id=:change"
                        + " ORDER BY c.created_at DESC,c.id DESC LIMIT :size OFFSET :skipped")
                .param("change", changeId)
                .param("size", size)
                .param("skipped", (long) page * size)
                .query((rs, row) -> GitHubOwnWorkRows.comment(rs))
                .list();
    }

    List<ThreadComment> threadComments(long changeId, int page, int size) {
        return jdbc.sql("""
                        SELECT c.native_id,c.body,c.created_at,c.html_url,c.diff_hunk,a.id AS author_id,
                            a.login AS author,a.type AS author_type,t.id AS thread_id,t.state,t.path,t.line,t.outdated,
                            resolver.login AS resolver
                        FROM github.review_comment c JOIN github.review_thread t ON t.id=c.thread_id
                        LEFT JOIN "user" a ON a.id=c.author_id LEFT JOIN "user" resolver ON resolver.id=t.resolved_by_id
                        WHERE c.pull_request_id=:change AND
                        """ + SUBMITTED + " ORDER BY t.state IS DISTINCT FROM 'UNRESOLVED',t.id DESC,c.created_at,c.id"
                        + " LIMIT :size OFFSET :skipped")
                .param("change", changeId)
                .param("size", size)
                .param("skipped", (long) page * size)
                .query((rs, row) -> new ThreadComment(
                        new CodeThread(
                                rs.getLong("thread_id"),
                                Objects.requireNonNull(rs.getString("state")),
                                rs.getString("resolver"),
                                rs.getString("path"),
                                rs.getObject("line", Integer.class),
                                rs.getObject("outdated", Boolean.class)),
                        GitHubOwnWorkRows.comment(rs),
                        rs.getString("diff_hunk")))
                .list();
    }

    List<ClosingIssue> closingIssues(long workspaceId, Reader reader, long changeId, int limit) {
        return scoped(
                        jdbc.sql("SELECT" + ISSUE_COLUMNS + ",w.body" + ISSUES
                                + " JOIN github.pull_request_closing_issue closes ON closes.issue_id=w.id"
                                + " JOIN github.pull_request own ON own.id=closes.pull_request_id"
                                + " WHERE own.id=:change AND own.author_id=ANY(:users) AND own.deleted_at IS NULL"
                                + " AND own.repository_id=w.repository_id AND" + SHOWN
                                + " ORDER BY w.number,w.id LIMIT :limit"),
                        workspaceId,
                        reader,
                        Feature.ISSUES)
                .param("change", changeId)
                .param("limit", limit)
                .query((rs, row) -> new ClosingIssue(work(rs), rs.getString("body")))
                .list();
    }

    ChangeContent content(long changeId, int commitLimit, int fileLimit) {
        var commits = jdbc.sql("""
                        SELECT r.name_with_owner AS repository,c.sha,c.message,c.html_url,c.authored_at
                        FROM github.pull_request_commit pc JOIN git_commit c ON c.id=pc.commit_id
                        JOIN github.repository r ON r.id=c.repository_id
                        WHERE pc.pull_request_id=:change ORDER BY c.authored_at,c.id LIMIT :limit
                        """)
                .param("change", changeId)
                .param("limit", commitLimit + 1)
                .query((rs, row) -> GitHubOwnWorkRows.commit(rs))
                .list();
        var files = jdbc.sql("""
                        SELECT f.filename,f.change_type,f.additions,f.deletions
                        FROM github.pull_request_commit pc JOIN git_commit c ON c.id=pc.commit_id
                        JOIN commit_file_change f ON f.commit_id=c.id
                        WHERE pc.pull_request_id=:change ORDER BY c.authored_at,c.id,f.id LIMIT :limit
                        """)
                .param("change", changeId)
                .param("limit", fileLimit + 1)
                .query((rs, row) -> new ChangedFile(
                        Objects.requireNonNull(rs.getString("filename")),
                        Objects.requireNonNull(rs.getString("change_type")),
                        rs.getInt("additions"),
                        rs.getInt("deletions")))
                .list();
        return jdbc.sql("""
                        SELECT w.reviewers_observed_at,ARRAY(SELECT l.name::text FROM github.pull_request_label pl
                                JOIN github.label l ON l.id=pl.label_id WHERE pl.pull_request_id=w.id ORDER BY l.name)
                                AS labels,
                            ARRAY(SELECT t.name::text FROM github.requested_team q JOIN github.team t ON t.id=q.team_id
                                WHERE q.pull_request_id=w.id ORDER BY t.name) AS teams,
                            (SELECT count(*) FROM github.pull_request_commit pc WHERE pc.pull_request_id=w.id) AS stored,
                            (SELECT count(c.git_details_captured_at) FROM github.pull_request_commit pc
                                JOIN git_commit c ON c.id=pc.commit_id WHERE pc.pull_request_id=w.id) AS captured
                        FROM github.pull_request w WHERE w.id=:change AND w.deleted_at IS NULL
                        """)
                .param("change", changeId)
                .query((rs, row) -> new ChangeContent(
                        strings(rs, "labels"),
                        reviewers(changeId),
                        strings(rs, "teams"),
                        instant(rs, "reviewers_observed_at"),
                        commits,
                        rs.getLong("stored"),
                        rs.getLong("captured"),
                        rs.getLong("captured") == 0 ? List.of() : files))
                .single();
    }

    /** GitHub lists only the reviewers it waits for, and gives a request no state. */
    private List<AskedReviewer> reviewers(long changeId) {
        return jdbc.sql("SELECT u.login FROM github.requested_reviewer q JOIN \"user\" u ON u.id=q.user_id"
                        + " WHERE q.pull_request_id=:change ORDER BY u.login")
                .param("change", changeId)
                .query((rs, row) -> new AskedReviewer(Objects.requireNonNull(rs.getString("login")), true, null))
                .list();
    }

    private static Person assignee(ResultSet rs) throws SQLException {
        return Objects.requireNonNull(person(rs, "id", "login", "type"));
    }
}
