package de.tum.cit.aet.hephaestus.work.integrations.gitlab;

import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.AWAITED;
import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.CHANGES;
import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.CHANGE_COLUMNS;
import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.ISSUES;
import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.ISSUE_COLUMNS;
import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.ISSUE_LABELS;
import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.LATEST;
import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.REVIEWS;
import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.SHOWN;
import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.code;
import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.instant;
import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.person;
import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.scoped;
import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.strings;
import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.work;

import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.GitLabGeneralWords;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Person;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.AskedReviewer;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Change;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.ChangeContent;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.ChangedFile;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.ClosingIssue;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.CodeThread;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Comment;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.IssueDetail;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.IssueLimits;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Reader;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Review;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.ThreadComment;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Work;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** One issue, or one merge request and its discussion, for the developer whose work it is. */
@Component
@RequiredArgsConstructor
class GitLabOwnWorkDetails {
    private static final String WRITTEN_NOTE = """
            SELECT n.native_id,n.body,n.created_at,n.web_url,a.id AS author_id,a.login AS author,a.type AS author_type
            FROM gitlab.note n LEFT JOIN "user" a ON a.id=n.author_id
            """;

    private static final String ON_CODE = "(n.new_path IS NOT NULL OR n.old_path IS NOT NULL)";

    private final JdbcClient jdbc;

    Optional<IssueDetail> issue(long workspaceId, Reader reader, long issueId, IssueLimits limits) {
        return scoped(
                        jdbc.sql("SELECT" + ISSUE_COLUMNS + ",w.closed_as_duplicate,w.description,w.user_notes_count,"
                                + "w.discussions_unstored_notes,w.child_items_total,w.child_items_closed,"
                                + "m.title AS milestone,m.due_on," + ISSUE_LABELS
                                + ",(SELECT count(*) FROM gitlab.issue c WHERE c.parent_issue_id=w.id"
                                + " AND c.deleted_at IS NULL) AS children"
                                + ",(SELECT count(*) FROM gitlab.issue c WHERE c.parent_issue_id=w.id"
                                + " AND c.deleted_at IS NULL AND c.state='closed') AS children_closed" + ISSUES
                                + " LEFT JOIN gitlab.milestone m ON m.id=w.milestone_id"
                                + " WHERE w.id=:issue AND (w.author_id=ANY(:users) OR EXISTS (SELECT 1"
                                + " FROM gitlab.issue_assignee mine WHERE mine.issue_id=w.id"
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
                        WRITTEN_NOTE + " WHERE n.issue_id=:issue ORDER BY n.created_at DESC,n.id DESC LIMIT :limit")
                .param("issue", issueId)
                .param("limit", limits.comments() + 1)
                .query((note, row) -> GitLabOwnWorkRows.comment(note))
                .list();
        Integer expected = rs.getObject("user_notes_count", Integer.class);
        Integer total = rs.getObject("child_items_total", Integer.class);
        Integer closed = rs.getObject("child_items_closed", Integer.class);
        // The stored children give the count only if none of them is missing.
        if (closed == null && total != null && rs.getInt("children") == total) closed = rs.getInt("children_closed");
        int related = limits.related() + 1;
        return new IssueDetail(
                work(rs, Set.of()),
                !"closed".equals(rs.getString("state"))
                        ? null
                        : rs.getBoolean("closed_as_duplicate") ? "DUPLICATE" : "COMPLETED",
                jdbc.sql("SELECT u.id,u.login,u.type FROM gitlab.issue_assignee a JOIN \"user\" u ON u.id=a.user_id"
                                + " WHERE a.issue_id=:issue ORDER BY u.login")
                        .param("issue", issueId)
                        .query((assignee, row) -> assignee(assignee))
                        .list(),
                strings(rs, "labels"),
                rs.getString("milestone"),
                instant(rs, "due_on"),
                rs.getString("description"),
                expected,
                latest,
                expected != null
                        && expected <= latest.size()
                        && "NONE".equals(rs.getString("discussions_unstored_notes")),
                related(workspaceId, reader, issueId, "w.id=(SELECT parent_issue_id FROM gitlab.issue WHERE id=:of)", 1)
                        .stream()
                        .findFirst()
                        .orElse(null),
                total,
                closed,
                related(workspaceId, reader, issueId, "w.parent_issue_id=:of", related),
                related(
                        workspaceId,
                        reader,
                        issueId,
                        "w.id IN (SELECT blocking_issue_id FROM gitlab.issue_blocking WHERE blocked_issue_id=:of)",
                        related),
                related(
                        workspaceId,
                        reader,
                        issueId,
                        "w.id IN (SELECT blocked_issue_id FROM gitlab.issue_blocking WHERE blocking_issue_id=:of)",
                        related),
                closingChanges(workspaceId, reader, issueId, limits.closingChanges() + 1));
    }

    /** Related work can be in another project, so each relation is read with the access of its own project. */
    private List<Work> related(long workspaceId, Reader reader, long issueId, String relation, int limit) {
        return scoped(
                        jdbc.sql("SELECT" + ISSUE_COLUMNS + ISSUES + " WHERE " + relation + " AND" + SHOWN
                                + " ORDER BY w.iid,w.id LIMIT :limit"),
                        workspaceId,
                        reader,
                        Feature.ISSUES)
                .param("of", issueId)
                .param("limit", limit)
                .query((rs, row) -> work(rs, Set.of()))
                .list();
    }

    private List<Work> closingChanges(long workspaceId, Reader reader, long issueId, int limit) {
        Set<Long> code = code(reader);
        return scoped(
                        jdbc.sql("SELECT" + CHANGE_COLUMNS + CHANGES
                                + " JOIN gitlab.merge_request_closing_issue closes ON closes.merge_request_id=w.id"
                                + " WHERE closes.issue_id=:issue AND" + SHOWN
                                + " ORDER BY w.created_at DESC,w.id DESC LIMIT :limit"),
                        workspaceId,
                        reader,
                        Feature.CHANGES)
                .param("issue", issueId)
                .param("limit", limit)
                .query((rs, row) -> work(rs, code))
                .list();
    }

    /** @param changeId one merge request in any state, or null for the open ones */
    List<Change> changes(long workspaceId, Reader reader, @Nullable Long changeId, int limit) {
        Set<Long> code = code(reader);
        var sql = scoped(
                        jdbc.sql("SELECT" + CHANGE_COLUMNS
                                + ",w.description,w.discussions_read_whole,w.discussions_unstored_notes,w.last_sync_at,"
                                + "w.approved,w.detailed_merge_status,w.source_branch,w.target_branch,w.head_sha,"
                                + "w.head_pipeline_sha,w.head_pipeline_status,w.head_pipeline_observed_at,w.commits,"
                                + "w.changed_files,merger.id AS merger_id,merger.login AS merger,"
                                + "merger.type AS merger_type,EXISTS (SELECT 1 FROM gitlab.reviewer r"
                                + " WHERE r.merge_request_id=w.id AND r.state='REQUESTED_CHANGES') AS refused,"
                                + "EXISTS (SELECT 1 FROM gitlab.approval stands WHERE stands.merge_request_id=w.id"
                                + " AND stands.withdrawn_at IS NULL) AS approval" + CHANGES
                                + " LEFT JOIN \"user\" merger ON merger.id=w.merge_user_id"
                                + " WHERE w.author_id=ANY(:users) AND "
                                + (changeId == null ? "w.state IN ('opened','locked')" : "w.id=:change") + " AND"
                                + SHOWN + LATEST),
                        workspaceId,
                        reader,
                        Feature.CHANGES,
                        Feature.FILES)
                .param("limit", limit);
        return (changeId == null ? sql : sql.param("change", changeId))
                .query((rs, row) -> change(rs, code))
                .list();
    }

    private static Change change(ResultSet rs, Set<Long> code) throws SQLException {
        Work work = work(rs, code);
        String status = rs.getString("detailed_merge_status");
        String head = rs.getString("head_sha");
        String pipeline = rs.getString("head_pipeline_sha");
        var decision = GitLabGeneralWords.reviewDecision(
                status, rs.getBoolean("refused"), rs.getObject("approved", Boolean.class), rs.getBoolean("approval"));
        var checks = GitLabGeneralWords.checks(pipeline, rs.getString("head_pipeline_status"));
        return new Change(
                work,
                rs.getString("description"),
                rs.getBoolean("discussions_read_whole") && "NONE".equals(rs.getString("discussions_unstored_notes")),
                (work.merged() || "OPEN".equals(work.state()) || head != null) ? work.merged() : null,
                person(rs, "merger_id", "merger", "merger_type"),
                instant(rs, "last_sync_at"),
                GitLabGeneralWords.mergeable(status),
                GitLabGeneralWords.mergeState(status),
                decision == null ? null : decision.name(),
                rs.getString("target_branch"),
                rs.getString("source_branch"),
                head,
                checks == null ? null : checks.name(),
                pipeline,
                instant(rs, "head_pipeline_observed_at"),
                rs.getObject("commits", Integer.class),
                rs.getObject("changed_files", Integer.class));
    }

    /** The standing verdicts come first: a comment that is newer than an approval does not take it back. */
    List<Review> reviews(long changeId, int limit) {
        return jdbc.sql("SELECT review.*,u.id AS user_id,u.login,u.type FROM " + REVIEWS
                        + " LEFT JOIN \"user\" u ON u.id=review.reviewer_id WHERE review.change_id=:change"
                        + " ORDER BY review.verdict='COMMENTED' OR review.dismissed,"
                        + "review.reviewed_at DESC NULLS LAST,review.id DESC LIMIT :limit")
                .param("change", changeId)
                .param("limit", limit)
                .query((rs, row) -> new Review(
                        person(rs, "user_id", "login", "type"),
                        Objects.requireNonNull(rs.getString("verdict")),
                        rs.getBoolean("dismissed"),
                        instant(rs, "reviewed_at"),
                        rs.getString("url"),
                        rs.getString("commit_sha"),
                        null))
                .list();
    }

    List<Comment> comments(long changeId, int page, int size) {
        return jdbc.sql(WRITTEN_NOTE + " WHERE n.merge_request_id=:change AND NOT " + ON_CODE
                        + " ORDER BY n.created_at DESC,n.id DESC LIMIT :size OFFSET :skipped")
                .param("change", changeId)
                .param("size", size)
                .param("skipped", (long) page * size)
                .query((rs, row) -> GitLabOwnWorkRows.comment(rs))
                .list();
    }

    List<ThreadComment> threadComments(long changeId, int page, int size) {
        return jdbc.sql("""
                        SELECT n.native_id,n.body,n.created_at,n.web_url,n.old_line,n.new_line,
                            a.id AS author_id,a.login AS author,a.type AS author_type,d.id AS thread_id,
                            coalesce(d.resolved,false) AS resolved,resolver.login AS resolver,
                            coalesce(n.new_path,n.old_path) AS path,coalesce(n.new_line,n.old_line) AS line
                        FROM gitlab.note n JOIN gitlab.discussion d ON d.id=n.discussion_id
                        LEFT JOIN "user" a ON a.id=n.author_id LEFT JOIN "user" resolver ON resolver.id=d.resolved_by_id
                        WHERE n.merge_request_id=:change AND
                        """ + ON_CODE + " ORDER BY coalesce(d.resolved,false),d.id DESC,n.created_at,n.id"
                        + " LIMIT :size OFFSET :skipped")
                .param("change", changeId)
                .param("size", size)
                .param("skipped", (long) page * size)
                .query((rs, row) -> new ThreadComment(
                        new CodeThread(
                                rs.getLong("thread_id"),
                                rs.getBoolean("resolved") ? "RESOLVED" : "UNRESOLVED",
                                rs.getString("resolver"),
                                rs.getString("path"),
                                rs.getObject("line", Integer.class),
                                // GitLab gives a position without a line once the line is no longer in the changes.
                                rs.getObject("line") == null),
                        GitLabOwnWorkRows.comment(rs),
                        lines(rs.getInt("old_line"), rs.getInt("new_line"))))
                .list();
    }

    /** GitLab gives no text of the changes with a note, only the line. */
    private static @Nullable String lines(int before, int after) {
        return before == 0 && after == 0 ? null : "@@ -%d,1 +%d,1 @@".formatted(before, after);
    }

    List<ClosingIssue> closingIssues(long workspaceId, Reader reader, long changeId, int limit) {
        return scoped(
                        jdbc.sql("SELECT" + ISSUE_COLUMNS + ",w.description" + ISSUES
                                + " JOIN gitlab.merge_request_closing_issue closes ON closes.issue_id=w.id"
                                + " JOIN gitlab.merge_request own ON own.id=closes.merge_request_id"
                                + " WHERE own.id=:change AND own.author_id=ANY(:users) AND own.deleted_at IS NULL"
                                + " AND own.project_id=w.project_id AND" + SHOWN + " ORDER BY w.iid,w.id LIMIT :limit"),
                        workspaceId,
                        reader,
                        Feature.ISSUES)
                .param("change", changeId)
                .param("limit", limit)
                .query((rs, row) -> new ClosingIssue(work(rs, Set.of()), rs.getString("description")))
                .list();
    }

    ChangeContent content(long changeId, int commitLimit, int fileLimit) {
        var commits = jdbc.sql("""
                        SELECT p.path_with_namespace AS project,c.sha,c.message,c.html_url,c.authored_at
                        FROM gitlab.merge_request_commit mc JOIN git_commit c ON c.id=mc.commit_id
                        JOIN gitlab.project p ON p.id=c.repository_id
                        WHERE mc.merge_request_id=:change ORDER BY c.authored_at,c.id LIMIT :limit
                        """)
                .param("change", changeId)
                .param("limit", commitLimit + 1)
                .query((rs, row) -> GitLabOwnWorkRows.commit(rs))
                .list();
        var files = jdbc.sql("""
                        SELECT f.filename,f.change_type,f.additions,f.deletions
                        FROM gitlab.merge_request_commit mc JOIN git_commit c ON c.id=mc.commit_id
                        JOIN commit_file_change f ON f.commit_id=c.id
                        WHERE mc.merge_request_id=:change ORDER BY c.authored_at,c.id,f.id LIMIT :limit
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
                        SELECT m.reviewers_observed_at,ARRAY(SELECT l.name::text FROM gitlab.merge_request_label ml
                                JOIN gitlab.label l ON l.id=ml.label_id WHERE ml.merge_request_id=m.id ORDER BY l.name) AS labels,
                            (SELECT count(*) FROM gitlab.merge_request_commit mc WHERE mc.merge_request_id=m.id) AS stored,
                            (SELECT count(c.git_details_captured_at) FROM gitlab.merge_request_commit mc
                                JOIN git_commit c ON c.id=mc.commit_id WHERE mc.merge_request_id=m.id) AS captured
                        FROM gitlab.merge_request m WHERE m.id=:change AND m.deleted_at IS NULL
                        """)
                .param("change", changeId)
                .query((rs, row) -> new ChangeContent(
                        strings(rs, "labels"),
                        reviewers(changeId),
                        List.of(),
                        instant(rs, "reviewers_observed_at"),
                        commits,
                        rs.getLong("stored"),
                        rs.getLong("captured"),
                        rs.getLong("captured") == 0 ? List.of() : files))
                .single();
    }

    private List<AskedReviewer> reviewers(long changeId) {
        return jdbc.sql("SELECT u.login,r.state," + AWAITED + " AS awaited FROM gitlab.reviewer r"
                        + " JOIN \"user\" u ON u.id=r.user_id WHERE r.merge_request_id=:change ORDER BY u.login")
                .param("change", changeId)
                .query((rs, row) -> new AskedReviewer(
                        Objects.requireNonNull(rs.getString("login")), rs.getBoolean("awaited"), rs.getString("state")))
                .list();
    }

    private static Person assignee(ResultSet rs) throws SQLException {
        return Objects.requireNonNull(person(rs, "id", "login", "type"));
    }
}
