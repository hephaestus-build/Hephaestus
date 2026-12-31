package de.tum.cit.aet.hephaestus.work.integrations.gitlab;

import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.AWAITED;
import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.CHANGES;
import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.CHANGE_COLUMNS;
import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.FOLLOWED;
import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.ISSUES;
import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.ISSUE_COLUMNS;
import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.ISSUE_LABELS;
import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.LATEST;
import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.REVIEWS;
import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.SHOWN;
import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.bigints;
import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.code;
import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.instant;
import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.scoped;
import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.strings;
import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.work;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.work.spi.ConversationUserCounts;
import de.tum.cit.aet.hephaestus.work.spi.ConversationWorkQuery.AssignedIssue;
import de.tum.cit.aet.hephaestus.work.spi.ConversationWorkQuery.RequestedReview;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** The developer's own GitLab work. Every read needs the feature of the project, also for the work of the author. */
@Component
@RequiredArgsConstructor
class GitLabOwnWork implements ToolOwnWork {
    /** Counts of one kind of row, over the merge requests or issues {@code w} that the developer can be shown. */
    private static final String COUNTS =
            """
            WITH mine AS MATERIALIZED (SELECT w.* FROM gitlab.merge_request w JOIN gitlab.project p ON p.id=w.project_id
                WHERE w.author_id=ANY(:users) AND
            """ + SHOWN + """
            ), others AS (SELECT w.* FROM gitlab.merge_request w JOIN gitlab.project p ON p.id=w.project_id WHERE
            """ + SHOWN + """
            ) SELECT
                (SELECT count(*) FROM mine WHERE state IN ('opened','locked')) AS open,
                (SELECT count(*) FROM mine WHERE merged_at>:weekAgo AND merged_at<=:now) AS merged,
                (SELECT count(*) FROM mine WHERE merged_at>:twoWeeksAgo AND merged_at<=:weekAgo) AS merged_before,
                (SELECT count(*) FROM others w JOIN
            """ + REVIEWS + """
                    ON review.change_id=w.id WHERE review.reviewer_id=ANY(:users)
                    AND review.reviewed_at>:weekAgo AND review.reviewed_at<=:now) AS given,
                (SELECT count(*) FROM others w JOIN
            """ + REVIEWS + """
                    ON review.change_id=w.id WHERE review.reviewer_id=ANY(:users)
                    AND review.reviewed_at>:twoWeeksAgo AND review.reviewed_at<=:weekAgo) AS given_before,
                (SELECT count(*) FROM mine w JOIN
            """ + REVIEWS + """
                    ON review.change_id=w.id WHERE review.reviewed_at>:weekAgo AND review.reviewed_at<=:now) AS received,
                (SELECT count(DISTINCT w.id) FROM others w JOIN gitlab.reviewer r ON r.merge_request_id=w.id
                    WHERE r.user_id=ANY(:users) AND NOT w.draft AND w.state IN ('opened','locked') AND
            """ + AWAITED + """
                ) AS pending,
                (SELECT count(*) FROM mine w JOIN gitlab.discussion d ON d.merge_request_id=w.id
                    WHERE w.state IN ('opened','locked') AND d.resolved IS NOT TRUE
                    AND EXISTS (SELECT 1 FROM gitlab.note n WHERE n.discussion_id=d.id
                        AND (n.new_path IS NOT NULL OR n.old_path IS NOT NULL))) AS unresolved
            """;

    private final JdbcClient jdbc;
    private final GitLabOwnWorkDetails details;

    @Override
    public Set<IntegrationKind> tools() {
        return Set.of(IntegrationKind.GITLAB);
    }

    @Override
    public ConversationUserCounts counts(
            long workspaceId, Reader reader, Instant twoWeeksAgo, Instant weekAgo, Instant now) {
        long issues = scoped(
                        jdbc.sql("SELECT count(*)" + ISSUES + " WHERE w.author_id=ANY(:users) AND w.state='opened' AND"
                                + SHOWN),
                        workspaceId,
                        reader,
                        Feature.ISSUES)
                .query(Long.class)
                .single();
        return scoped(jdbc.sql(COUNTS), workspaceId, reader, Feature.CHANGES)
                .param("twoWeeksAgo", Timestamp.from(twoWeeksAgo))
                .param("weekAgo", Timestamp.from(weekAgo))
                .param("now", Timestamp.from(now))
                .query((rs, row) -> new ConversationUserCounts(
                        rs.getLong("open"),
                        rs.getLong("merged"),
                        rs.getLong("merged_before"),
                        issues,
                        rs.getLong("given"),
                        rs.getLong("given_before"),
                        rs.getLong("received"),
                        rs.getLong("pending"),
                        rs.getLong("unresolved")))
                .single();
    }

    @Override
    public List<AssignedIssue> assignedOpenIssues(long workspaceId, Reader reader) {
        return scoped(
                        jdbc.sql("SELECT" + ISSUE_COLUMNS + ",m.title AS milestone,m.due_on," + ISSUE_LABELS + ISSUES
                                + " LEFT JOIN gitlab.milestone m ON m.id=w.milestone_id"
                                + " WHERE w.state='opened' AND EXISTS (SELECT 1 FROM gitlab.issue_assignee assigned"
                                + " WHERE assigned.issue_id=w.id AND assigned.user_id=ANY(:users)) AND" + SHOWN
                                + " ORDER BY w.created_at DESC,w.id DESC"),
                        workspaceId,
                        reader,
                        Feature.ISSUES)
                .query((rs, row) -> new AssignedIssue(
                        rs.getLong("id"),
                        rs.getInt("iid"),
                        rs.getString("title"),
                        rs.getString("web_url"),
                        rs.getString("project"),
                        rs.getString("milestone"),
                        instant(rs, "due_on"),
                        instant(rs, "created_at"),
                        instant(rs, "updated_at"),
                        strings(rs, "labels")))
                .list();
    }

    @Override
    public List<RequestedReview> pendingReviewRequests(long workspaceId, Reader reader) {
        return scoped(
                        jdbc.sql("SELECT" + CHANGE_COLUMNS + CHANGES
                                + " WHERE NOT w.draft AND w.state IN ('opened','locked') AND EXISTS (SELECT 1"
                                + " FROM gitlab.reviewer r WHERE r.merge_request_id=w.id AND r.user_id=ANY(:users) AND "
                                + AWAITED + ") AND" + SHOWN + " ORDER BY w.created_at DESC"),
                        workspaceId,
                        reader,
                        Feature.CHANGES)
                .query((rs, row) -> new RequestedReview(
                        rs.getLong("id"),
                        rs.getInt("iid"),
                        rs.getString("title"),
                        rs.getString("web_url"),
                        rs.getString("author"),
                        rs.getString("project"),
                        instant(rs, "created_at")))
                .list();
    }

    @Override
    public List<RecentWork> recentChanges(long workspaceId, Reader reader, int limit) {
        Set<Long> code = code(reader);
        return scoped(
                        jdbc.sql("SELECT" + CHANGE_COLUMNS + ",w.additions,w.deletions,w.source_branch" + CHANGES
                                + " WHERE w.author_id=ANY(:users) AND" + SHOWN + LATEST),
                        workspaceId,
                        reader,
                        Feature.CHANGES)
                .param("limit", limit)
                .query((rs, row) -> {
                    Work work = work(rs, code);
                    boolean readable = work.codeReadable();
                    return new RecentWork(
                            work,
                            List.of(),
                            readable ? rs.getObject("additions", Integer.class) : null,
                            readable ? rs.getObject("deletions", Integer.class) : null,
                            readable ? rs.getString("source_branch") : null);
                })
                .list();
    }

    @Override
    public List<RecentWork> recentIssues(long workspaceId, Reader reader, int limit) {
        return scoped(
                        jdbc.sql("SELECT" + ISSUE_COLUMNS + "," + ISSUE_LABELS + ISSUES
                                + " WHERE w.author_id=ANY(:users) AND" + SHOWN + LATEST),
                        workspaceId,
                        reader,
                        Feature.ISSUES)
                .param("limit", limit)
                .query((rs, row) -> new RecentWork(work(rs, Set.of()), strings(rs, "labels"), null, null, null))
                .list();
    }

    @Override
    public Activity activity(long workspaceId, Reader reader, Instant since, int workLimit, int rowLimit) {
        Set<Long> code = code(reader);
        return new Activity(
                scoped(
                                jdbc.sql("SELECT" + CHANGE_COLUMNS + CHANGES + " WHERE w.author_id=ANY(:users)"
                                        + " AND (w.created_at>=:since OR w.merged_at>=:since OR w.closed_at>=:since) AND"
                                        + SHOWN
                                        + " ORDER BY coalesce(w.merged_at,w.closed_at,w.created_at) DESC,w.id DESC"
                                        + " LIMIT :limit"),
                                workspaceId,
                                reader,
                                Feature.CHANGES)
                        .param("since", Timestamp.from(since))
                        .param("limit", workLimit)
                        .query((rs, row) -> work(rs, code))
                        .list(),
                scoped(
                                jdbc.sql("SELECT" + ISSUE_COLUMNS + ISSUES + " WHERE w.author_id=ANY(:users)"
                                        + " AND (w.created_at>=:since OR w.closed_at>=:since) AND" + SHOWN
                                        + " ORDER BY coalesce(w.closed_at,w.created_at) DESC,w.id DESC LIMIT :limit"),
                                workspaceId,
                                reader,
                                Feature.ISSUES)
                        .param("since", Timestamp.from(since))
                        .param("limit", workLimit)
                        .query((rs, row) -> work(rs, code))
                        .list(),
                scoped(
                                jdbc.sql("SELECT" + CHANGE_COLUMNS + ",review.verdict,review.reviewed_at,review.url"
                                        + CHANGES + " JOIN " + REVIEWS + " ON review.change_id=w.id"
                                        + " WHERE review.reviewer_id=ANY(:users) AND review.reviewed_at>=:since"
                                        + " AND (w.author_id IS NULL OR NOT w.author_id=ANY(:users)) AND" + SHOWN
                                        + " ORDER BY review.reviewed_at DESC,review.id DESC LIMIT :limit"),
                                workspaceId,
                                reader,
                                Feature.CHANGES)
                        .param("since", Timestamp.from(since))
                        .param("limit", rowLimit)
                        .query((rs, row) -> new GivenReview(
                                work(rs, code),
                                Objects.requireNonNull(rs.getString("verdict")),
                                instant(rs, "reviewed_at"),
                                rs.getString("url"),
                                null))
                        .list(),
                written(workspaceId, reader, since, rowLimit, false),
                written(workspaceId, reader, since, rowLimit, true),
                scoped(
                                jdbc.sql(
                                        "SELECT p.path_with_namespace AS project,c.sha,c.message,c.html_url,c.authored_at"
                                                + " FROM git_commit c JOIN gitlab.project p ON p.id=c.repository_id"
                                                + " WHERE c.author_id=ANY(:users) AND c.authored_at>=:since"
                                                + " AND p.id=ANY(:projects) AND" + FOLLOWED
                                                + " ORDER BY c.authored_at DESC,c.id DESC LIMIT :limit"),
                                workspaceId,
                                reader,
                                Feature.FILES)
                        .param("since", Timestamp.from(since))
                        .param("limit", rowLimit)
                        .query((rs, row) -> GitLabOwnWorkRows.commit(rs))
                        .list());
    }

    /** The notes that the developer wrote: those on the code of a merge request, or all the others. */
    private List<WrittenComment> written(long workspaceId, Reader reader, Instant since, int limit, boolean inline) {
        Set<Long> code = code(reader);
        String columns = ",n.body,n.web_url AS note_url,n.created_at AS note_at,n.id AS note_id"
                + ",coalesce(n.new_path,n.old_path) AS path";
        String own = " WHERE n.author_id=ANY(:users) AND n.created_at>=:since AND ";
        String changes =
                "SELECT" + CHANGE_COLUMNS + columns + CHANGES + " JOIN gitlab.note n ON n.merge_request_id=w.id" + own
                        + (inline ? "" : "NOT ") + "(n.new_path IS NOT NULL OR n.old_path IS NOT NULL) AND" + SHOWN;
        String issues = "SELECT" + ISSUE_COLUMNS + columns + ISSUES + " JOIN gitlab.note n ON n.issue_id=w.id" + own
                + SHOWN.replace(":projects", ":issueProjects");
        String all = inline ? changes : changes + " UNION ALL " + issues;
        return scoped(
                        jdbc.sql("SELECT * FROM (" + all + ") found ORDER BY note_at DESC,note_id DESC LIMIT :limit"),
                        workspaceId,
                        reader,
                        inline ? new Feature[] {Feature.CHANGES, Feature.FILES} : new Feature[] {Feature.CHANGES})
                .param("issueProjects", bigints(reader.repositories(Feature.ISSUES)))
                .param("since", Timestamp.from(since))
                .param("limit", limit)
                .query((rs, row) -> new WrittenComment(
                        work(rs, code),
                        rs.getString("path"),
                        instant(rs, "note_at"),
                        rs.getString("note_url"),
                        rs.getString("body")))
                .list();
    }

    @Override
    public Optional<IssueDetail> issue(long workspaceId, Reader reader, long issueId, IssueLimits limits) {
        return details.issue(workspaceId, reader, issueId, limits);
    }

    @Override
    public List<Change> openChanges(long workspaceId, Reader reader, int limit) {
        return details.changes(workspaceId, reader, null, limit);
    }

    @Override
    public Optional<Change> change(long workspaceId, Reader reader, long changeId) {
        return details.changes(workspaceId, reader, changeId, 1).stream().findFirst();
    }

    @Override
    public List<Review> latestReviews(Reader reader, long changeId, int limit) {
        return details.reviews(changeId, limit);
    }

    @Override
    public List<Comment> comments(long changeId, int page, int size) {
        return details.comments(changeId, page, size);
    }

    @Override
    public List<ThreadComment> threadComments(Reader reader, long changeId, int page, int size) {
        return details.threadComments(changeId, page, size);
    }

    @Override
    public List<ClosingIssue> closingIssues(long workspaceId, Reader reader, long changeId, int limit) {
        return details.closingIssues(workspaceId, reader, changeId, limit);
    }

    @Override
    public ChangeContent content(long workspaceId, Reader reader, long changeId, int commitLimit, int fileLimit) {
        return details.content(changeId, commitLimit, fileLimit);
    }
}
