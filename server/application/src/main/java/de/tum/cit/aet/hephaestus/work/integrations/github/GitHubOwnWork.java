package de.tum.cit.aet.hephaestus.work.integrations.github;

import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.CHANGES;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.CHANGE_COLUMNS;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.FOLLOWED;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.ISSUES;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.ISSUE_COLUMNS;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.ISSUE_LABELS;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.LATEST;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.MONITORED;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.READABLE;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.SHOWN;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.SUBMITTED;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.bigints;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.instant;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.scoped;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.strings;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.work;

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

/**
 * The developer's own GitHub work. The authors see their own work in each repository that the workspace monitors. Work of
 * other people needs the feature of the repository.
 */
@Component
@RequiredArgsConstructor
class GitHubOwnWork implements ToolOwnWork {
    private static final String COUNTS = """
            WITH mine AS MATERIALIZED (SELECT w.* FROM github.pull_request w JOIN github.repository r ON r.id=w.repository_id
                WHERE w.author_id=ANY(:users) AND
            """ + MONITORED + """
            ), readable AS (SELECT w.* FROM github.pull_request w JOIN github.repository r ON r.id=w.repository_id WHERE
            """ + READABLE + """
            ) SELECT
                (SELECT count(*) FROM mine WHERE state='OPEN') AS open,
                (SELECT count(*) FROM mine WHERE merged_at>:weekAgo AND merged_at<=:now) AS merged,
                (SELECT count(*) FROM mine WHERE merged_at>:twoWeeksAgo AND merged_at<=:weekAgo) AS merged_before,
                (SELECT count(*) FROM readable w JOIN github.review v ON v.pull_request_id=w.id
                    WHERE v.author_id=ANY(:users) AND v.submitted_at>:weekAgo AND v.submitted_at<=:now) AS given,
                (SELECT count(*) FROM readable w JOIN github.review v ON v.pull_request_id=w.id
                    WHERE v.author_id=ANY(:users) AND v.submitted_at>:twoWeeksAgo AND v.submitted_at<=:weekAgo)
                    AS given_before,
                (SELECT count(*) FROM mine w JOIN github.review v ON v.pull_request_id=w.id
                    WHERE v.submitted_at>:weekAgo AND v.submitted_at<=:now) AS received,
                (SELECT count(DISTINCT w.id) FROM readable w JOIN github.requested_reviewer q ON q.pull_request_id=w.id
                    WHERE q.user_id=ANY(:users) AND w.draft IS FALSE AND w.state='OPEN') AS pending,
                (SELECT count(*) FROM mine w JOIN github.review_thread t ON t.pull_request_id=w.id
                    WHERE w.state='OPEN' AND t.state='UNRESOLVED'
                    AND EXISTS (SELECT 1 FROM github.review_comment c WHERE c.thread_id=t.id)) AS unresolved
            """;

    private final JdbcClient jdbc;
    private final GitHubOwnWorkDetails details;

    @Override
    public Set<IntegrationKind> tools() {
        return Set.of(IntegrationKind.GITHUB);
    }

    @Override
    public ConversationUserCounts counts(
            long workspaceId, Reader reader, Instant twoWeeksAgo, Instant weekAgo, Instant now) {
        long issues = scoped(
                        jdbc.sql("SELECT count(*)" + ISSUES + " WHERE w.author_id=ANY(:users) AND w.state='OPEN' AND"
                                + MONITORED),
                        workspaceId,
                        reader)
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
                                + " LEFT JOIN github.milestone m ON m.id=w.milestone_id"
                                + " WHERE w.state='OPEN' AND EXISTS (SELECT 1 FROM github.issue_assignee assigned"
                                + " WHERE assigned.issue_id=w.id AND assigned.user_id=ANY(:users)) AND" + SHOWN
                                + " ORDER BY w.created_at DESC,w.id DESC"),
                        workspaceId,
                        reader,
                        Feature.ISSUES)
                .query((rs, row) -> new AssignedIssue(
                        rs.getLong("id"),
                        rs.getInt("number"),
                        rs.getString("title"),
                        rs.getString("html_url"),
                        rs.getString("repository"),
                        rs.getString("milestone"),
                        instant(rs, "due_on"),
                        instant(rs, "created_at"),
                        instant(rs, "updated_at"),
                        strings(rs, "labels")))
                .list();
    }

    /** GitHub lists only the reviewers it waits for, so each request still asks for a verdict. */
    @Override
    public List<RequestedReview> pendingReviewRequests(long workspaceId, Reader reader) {
        return scoped(
                        jdbc.sql("SELECT" + CHANGE_COLUMNS + CHANGES
                                + " WHERE w.draft IS FALSE AND w.state='OPEN' AND EXISTS (SELECT 1"
                                + " FROM github.requested_reviewer q WHERE q.pull_request_id=w.id"
                                + " AND q.user_id=ANY(:users)) AND" + READABLE + " ORDER BY w.created_at DESC"),
                        workspaceId,
                        reader,
                        Feature.CHANGES)
                .query((rs, row) -> new RequestedReview(
                        rs.getLong("id"),
                        rs.getInt("number"),
                        rs.getString("title"),
                        rs.getString("html_url"),
                        rs.getString("author"),
                        rs.getString("repository"),
                        instant(rs, "created_at")))
                .list();
    }

    @Override
    public List<RecentWork> recentChanges(long workspaceId, Reader reader, int limit) {
        return scoped(
                        jdbc.sql("SELECT" + CHANGE_COLUMNS + ",w.additions,w.deletions,w.head_ref_name,"
                                + GitHubOwnWorkDetails.COUNTED + CHANGES + " WHERE w.author_id=ANY(:users) AND"
                                + MONITORED + LATEST),
                        workspaceId,
                        reader)
                .param("limit", limit)
                .query((rs, row) -> {
                    boolean counted = rs.getBoolean("counted");
                    return new RecentWork(
                            work(rs),
                            List.of(),
                            counted ? rs.getObject("additions", Integer.class) : null,
                            counted ? rs.getObject("deletions", Integer.class) : null,
                            rs.getString("head_ref_name"));
                })
                .list();
    }

    @Override
    public List<RecentWork> recentIssues(long workspaceId, Reader reader, int limit) {
        return scoped(
                        jdbc.sql("SELECT" + ISSUE_COLUMNS + "," + ISSUE_LABELS + ISSUES
                                + " WHERE w.author_id=ANY(:users) AND" + MONITORED + LATEST),
                        workspaceId,
                        reader)
                .param("limit", limit)
                .query((rs, row) -> new RecentWork(work(rs), strings(rs, "labels"), null, null, null))
                .list();
    }

    @Override
    public Activity activity(long workspaceId, Reader reader, Instant since, int workLimit, int rowLimit) {
        return new Activity(
                scoped(
                                jdbc.sql("SELECT" + CHANGE_COLUMNS + CHANGES + " WHERE w.author_id=ANY(:users)"
                                        + " AND (w.created_at>=:since OR w.merged_at>=:since OR w.closed_at>=:since) AND"
                                        + MONITORED
                                        + " ORDER BY coalesce(w.merged_at,w.closed_at,w.created_at) DESC,w.id DESC"
                                        + " LIMIT :limit"),
                                workspaceId,
                                reader)
                        .param("since", Timestamp.from(since))
                        .param("limit", workLimit)
                        .query((rs, row) -> work(rs))
                        .list(),
                scoped(
                                jdbc.sql("SELECT" + ISSUE_COLUMNS + ISSUES + " WHERE w.author_id=ANY(:users)"
                                        + " AND (w.created_at>=:since OR w.closed_at>=:since) AND" + MONITORED
                                        + " ORDER BY coalesce(w.closed_at,w.created_at) DESC,w.id DESC LIMIT :limit"),
                                workspaceId,
                                reader)
                        .param("since", Timestamp.from(since))
                        .param("limit", workLimit)
                        .query((rs, row) -> work(rs))
                        .list(),
                scoped(
                                jdbc.sql("SELECT" + CHANGE_COLUMNS + ",v.state AS verdict,v.submitted_at,"
                                        + "v.html_url AS review_url,v.body" + CHANGES
                                        + " JOIN github.review v ON v.pull_request_id=w.id"
                                        + " WHERE v.author_id=ANY(:users) AND v.submitted_at>=:since"
                                        + " AND (w.author_id IS NULL OR NOT w.author_id=ANY(:users)) AND" + READABLE
                                        + " ORDER BY v.submitted_at DESC,v.id DESC LIMIT :limit"),
                                workspaceId,
                                reader,
                                Feature.CHANGES)
                        .param("since", Timestamp.from(since))
                        .param("limit", rowLimit)
                        .query((rs, row) -> new GivenReview(
                                work(rs),
                                Objects.requireNonNull(rs.getString("verdict")),
                                instant(rs, "submitted_at"),
                                rs.getString("review_url"),
                                rs.getString("body")))
                        .list(),
                comments(workspaceId, reader, since, rowLimit),
                inline(workspaceId, reader, since, rowLimit),
                scoped(
                                jdbc.sql(
                                        "SELECT r.name_with_owner AS repository,c.sha,c.message,c.html_url,c.authored_at"
                                                + " FROM git_commit c JOIN github.repository r ON r.id=c.repository_id"
                                                + " WHERE c.author_id=ANY(:users) AND c.authored_at>=:since AND"
                                                + FOLLOWED + " ORDER BY c.authored_at DESC,c.id DESC LIMIT :limit"),
                                workspaceId,
                                reader)
                        .param("since", Timestamp.from(since))
                        .param("limit", rowLimit)
                        .query((rs, row) -> GitHubOwnWorkRows.commit(rs))
                        .list());
    }

    /** The general comments that the developer wrote on issues and pull requests. */
    private List<WrittenComment> comments(long workspaceId, Reader reader, Instant since, int limit) {
        String columns = ",c.body,c.html_url AS comment_url,c.created_at AS comment_at,c.id AS comment_id";
        String own = " WHERE c.author_id=ANY(:users) AND c.created_at>=:since AND";
        return scoped(
                        jdbc.sql("SELECT * FROM (SELECT" + CHANGE_COLUMNS + columns + CHANGES
                                + " JOIN github.comment c ON c.pull_request_id=w.id" + own + SHOWN + " UNION ALL SELECT"
                                + ISSUE_COLUMNS + columns + ISSUES + " JOIN github.comment c ON c.issue_id=w.id" + own
                                + SHOWN.replace(":repositories", ":issueRepositories")
                                + ") found ORDER BY comment_at DESC,comment_id DESC LIMIT :limit"),
                        workspaceId,
                        reader,
                        Feature.CHANGES)
                .param("issueRepositories", bigints(reader.repositories(Feature.ISSUES)))
                .param("since", Timestamp.from(since))
                .param("limit", limit)
                .query((rs, row) -> new WrittenComment(
                        work(rs), null, instant(rs, "comment_at"), rs.getString("comment_url"), rs.getString("body")))
                .list();
    }

    /** The comments in the code that the developer wrote and submitted. */
    private List<WrittenComment> inline(long workspaceId, Reader reader, Instant since, int limit) {
        return scoped(
                        jdbc.sql("SELECT" + CHANGE_COLUMNS
                                + ",c.path,c.body,c.html_url AS comment_url,c.created_at AS comment_at" + CHANGES
                                + " JOIN github.review_comment c ON c.pull_request_id=w.id"
                                + " WHERE c.author_id=ANY(:users) AND c.created_at>=:since AND" + SUBMITTED + " AND"
                                + SHOWN + " ORDER BY c.created_at DESC,c.id DESC LIMIT :limit"),
                        workspaceId,
                        reader,
                        Feature.CHANGES,
                        Feature.FILES)
                .param("since", Timestamp.from(since))
                .param("limit", limit)
                .query((rs, row) -> new WrittenComment(
                        work(rs),
                        rs.getString("path"),
                        instant(rs, "comment_at"),
                        rs.getString("comment_url"),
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
