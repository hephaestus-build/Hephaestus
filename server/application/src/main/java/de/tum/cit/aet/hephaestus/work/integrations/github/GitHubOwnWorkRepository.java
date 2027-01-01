package de.tum.cit.aet.hephaestus.work.integrations.github;

import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.CHANGES;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.CHANGE_COLUMNS;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.COUNTED;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.FOLLOWED;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.ISSUES;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.ISSUE_COLUMNS;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.ISSUE_LABELS;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.MONITORED;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.OWN;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.READABLE;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.SHOWN;
import static de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.SUBMITTED;

import de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.AuthorRow;
import de.tum.cit.aet.hephaestus.work.integrations.github.GitHubOwnWorkRows.CommitRow;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest.PullRequest;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * The lists of {@link GitHubOwnWork}. {@code users} are the developer's users on the server {@code provider}, and
 * {@code repositories} those whose work of other people the developer can read.
 */
@Transactional(readOnly = true)
interface GitHubOwnWorkRepository extends Repository<PullRequest, Long> {
    String LATEST = " ORDER BY coalesce(w.updated_at,w.created_at) DESC NULLS LAST,w.id DESC LIMIT :limit";

    /** The newest {@code limit} rows from {@code since} on. */
    record Latest(Instant since, int limit) {}

    /** The comments {@code c} that the developer wrote. */
    String WRITTEN = " WHERE c.author_id=ANY(CAST(:users AS bigint[])) AND c.created_at>=:#{#latest.since()} AND ";

    String COMMENT_COLUMNS = ",c.body,c.html_url AS comment_url,c.created_at AS comment_at";

    /** As {@link GitHubOwnWorkRows#SHOWN}, with the repositories whose issues the developer can read. */
    String ISSUE_SHOWN = """
             (w.repository_id=ANY(CAST(:issueRepositories AS bigint[])) OR w.author_id=ANY(CAST(:users AS bigint[]))) AND
            """ + MONITORED;

    /** The columns of {@link GitHubOwnWorkRows#ISSUE_COLUMNS} and {@link GitHubOwnWorkRows#CHANGE_COLUMNS}. */
    interface WorkRow extends AuthorRow {
        long getId();

        boolean getChange();

        int getNumber();

        @Nullable
        String getTitle();

        @Nullable
        String getHtmlUrl();

        long getRepositoryId();

        @Nullable
        String getRepository();

        @Nullable
        String getState();

        @Nullable
        Boolean getDraft();

        @Nullable
        Boolean getMerged();

        @Nullable
        Instant getCreatedAt();

        @Nullable
        Instant getUpdatedAt();

        @Nullable
        Instant getClosedAt();

        @Nullable
        Instant getMergedAt();
    }

    @NativeQuery("SELECT count(*)" + ISSUES + " WHERE w.state='OPEN' AND" + OWN + MONITORED)
    long countOpenIssues(long workspaceId, long provider, Long[] users);

    /** This week ends {@code now}, and the week before it ends {@code weekAgo}. */
    record Weeks(Instant twoWeeksAgo, Instant weekAgo, Instant now) {}

    interface CountsRow {
        long getOpen();

        long getMerged();

        long getMergedBefore();

        long getGiven();

        long getGivenBefore();

        long getReceived();

        long getPending();

        long getUnresolved();
    }

    @NativeQuery("""
        WITH mine AS MATERIALIZED (SELECT w.* FROM github.pull_request w JOIN github.repository r ON r.id=w.repository_id
            WHERE
        """ + OWN + MONITORED + """
        ), readable AS (SELECT w.* FROM github.pull_request w JOIN github.repository r ON r.id=w.repository_id WHERE
        """ + READABLE + """
        ) SELECT
            (SELECT count(*) FROM mine WHERE state='OPEN') AS open,
            (SELECT count(*) FROM mine WHERE merged_at>:#{#weeks.weekAgo()} AND merged_at<=:#{#weeks.now()}) AS merged,
            (SELECT count(*) FROM mine WHERE merged_at>:#{#weeks.twoWeeksAgo()} AND merged_at<=:#{#weeks.weekAgo()}) AS merged_before,
            (SELECT count(*) FROM readable w JOIN github.review v ON v.pull_request_id=w.id
                WHERE v.author_id=ANY(CAST(:users AS bigint[])) AND v.submitted_at>:#{#weeks.weekAgo()} AND v.submitted_at<=:#{#weeks.now()})
                AS given,
            (SELECT count(*) FROM readable w JOIN github.review v ON v.pull_request_id=w.id
                WHERE v.author_id=ANY(CAST(:users AS bigint[])) AND v.submitted_at>:#{#weeks.twoWeeksAgo()}
                AND v.submitted_at<=:#{#weeks.weekAgo()}) AS given_before,
            (SELECT count(*) FROM mine w JOIN github.review v ON v.pull_request_id=w.id
                WHERE v.submitted_at>:#{#weeks.weekAgo()} AND v.submitted_at<=:#{#weeks.now()}) AS received,
            (SELECT count(DISTINCT w.id) FROM readable w JOIN github.requested_reviewer q ON q.pull_request_id=w.id
                WHERE q.user_id=ANY(CAST(:users AS bigint[])) AND w.draft IS FALSE AND w.state='OPEN') AS pending,
            (SELECT count(*) FROM mine w JOIN github.review_thread t ON t.pull_request_id=w.id
                WHERE w.state='OPEN' AND t.state='UNRESOLVED'
                AND EXISTS (SELECT 1 FROM github.review_comment c WHERE c.thread_id=t.id)) AS unresolved
        """)
    CountsRow countChanges(long workspaceId, long provider, Long[] users, Long[] repositories, Weeks weeks);

    interface AssignedRow extends WorkRow {
        @Nullable
        String getMilestone();

        @Nullable
        Instant getDueOn();

        List<String> getLabels();
    }

    @NativeQuery("SELECT" + ISSUE_COLUMNS + ",m.title AS milestone,m.due_on," + ISSUE_LABELS + ISSUES + """
        LEFT JOIN github.milestone m ON m.id=w.milestone_id
        WHERE w.state='OPEN' AND EXISTS (SELECT 1 FROM github.issue_assignee assigned
            WHERE assigned.issue_id=w.id AND assigned.user_id=ANY(CAST(:users AS bigint[]))) AND
        """ + SHOWN
            + " ORDER BY w.created_at DESC,w.id DESC")
    List<AssignedRow> findAssignedIssues(long workspaceId, long provider, Long[] users, Long[] repositories);

    /** GitHub lists only the reviewers it waits for, so each request still asks for a verdict. */
    @NativeQuery("SELECT" + CHANGE_COLUMNS + CHANGES + """
        WHERE w.draft IS FALSE AND w.state='OPEN' AND EXISTS (SELECT 1 FROM github.requested_reviewer q
            WHERE q.pull_request_id=w.id AND q.user_id=ANY(CAST(:users AS bigint[]))) AND
        """ + READABLE + " ORDER BY w.created_at DESC")
    List<WorkRow> findRequestedReviews(long workspaceId, long provider, Long[] users, Long[] repositories);

    interface RecentChangeRow extends WorkRow {
        boolean getCounted();

        @Nullable
        Integer getAdditions();

        @Nullable
        Integer getDeletions();

        @Nullable
        String getHeadRefName();
    }

    @NativeQuery("SELECT" + CHANGE_COLUMNS + ",w.additions,w.deletions,w.head_ref_name," + COUNTED + CHANGES + " WHERE"
            + OWN + MONITORED + LATEST)
    List<RecentChangeRow> findRecentChanges(long workspaceId, long provider, Long[] users, int limit);

    interface RecentIssueRow extends WorkRow {
        List<String> getLabels();
    }

    @NativeQuery("SELECT" + ISSUE_COLUMNS + "," + ISSUE_LABELS + ISSUES + " WHERE" + OWN + MONITORED + LATEST)
    List<RecentIssueRow> findRecentIssues(long workspaceId, long provider, Long[] users, int limit);

    @NativeQuery("SELECT" + CHANGE_COLUMNS + CHANGES
            + " WHERE (w.created_at>=:since OR w.merged_at>=:since OR w.closed_at>=:since) AND" + OWN + MONITORED
            + " ORDER BY coalesce(w.merged_at,w.closed_at,w.created_at) DESC,w.id DESC LIMIT :limit")
    List<WorkRow> findActiveChanges(long workspaceId, long provider, Long[] users, Instant since, int limit);

    @NativeQuery("SELECT" + ISSUE_COLUMNS + ISSUES + " WHERE (w.created_at>=:since OR w.closed_at>=:since) AND" + OWN
            + MONITORED + " ORDER BY coalesce(w.closed_at,w.created_at) DESC,w.id DESC LIMIT :limit")
    List<WorkRow> findActiveIssues(long workspaceId, long provider, Long[] users, Instant since, int limit);

    interface GivenReviewRow extends WorkRow {
        String getVerdict();

        @Nullable
        Instant getSubmittedAt();

        @Nullable
        String getReviewUrl();

        @Nullable
        String getBody();
    }

    @NativeQuery("SELECT" + CHANGE_COLUMNS + ",v.state AS verdict,v.submitted_at,v.html_url AS review_url,v.body"
            + CHANGES + """
        JOIN github.review v ON v.pull_request_id=w.id
        WHERE v.author_id=ANY(CAST(:users AS bigint[])) AND v.submitted_at>=:since
            AND (w.author_id IS NULL OR NOT w.author_id=ANY(CAST(:users AS bigint[]))) AND
        """ + READABLE + " ORDER BY v.submitted_at DESC,v.id DESC LIMIT :limit")
    List<GivenReviewRow> findGivenReviews(
            long workspaceId, long provider, Long[] users, Long[] repositories, Instant since, int limit);

    interface WrittenCommentRow extends WorkRow {
        @Nullable
        String getBody();

        @Nullable
        String getCommentUrl();

        @Nullable
        Instant getCommentAt();
    }

    @NativeQuery("SELECT * FROM (SELECT" + CHANGE_COLUMNS + COMMENT_COLUMNS + ",c.id AS comment_id" + CHANGES
            + " JOIN github.comment c ON c.pull_request_id=w.id" + WRITTEN + SHOWN + " UNION ALL SELECT"
            + ISSUE_COLUMNS + COMMENT_COLUMNS + ",c.id AS comment_id" + ISSUES
            + " JOIN github.comment c ON c.issue_id=w.id" + WRITTEN + ISSUE_SHOWN
            + ") found ORDER BY comment_at DESC,comment_id DESC LIMIT :#{#latest.limit()}")
    List<WrittenCommentRow> findWrittenComments(
            long workspaceId,
            long provider,
            Long[] users,
            Long[] repositories,
            Long[] issueRepositories,
            Latest latest);

    interface CodeCommentRow extends WrittenCommentRow {
        @Nullable
        String getPath();
    }

    @NativeQuery("SELECT" + CHANGE_COLUMNS + ",c.path" + COMMENT_COLUMNS + CHANGES
            + " JOIN github.review_comment c ON c.pull_request_id=w.id" + WRITTEN + SUBMITTED + " AND" + SHOWN
            + " ORDER BY c.created_at DESC,c.id DESC LIMIT :#{#latest.limit()}")
    List<CodeCommentRow> findCodeComments(
            long workspaceId, long provider, Long[] users, Long[] repositories, Latest latest);

    @NativeQuery("""
        SELECT r.name_with_owner AS repository,c.sha,c.message,c.html_url,c.authored_at
        FROM git_commit c JOIN github.repository r ON r.id=c.repository_id
        WHERE c.author_id=ANY(CAST(:users AS bigint[])) AND c.authored_at>=:since AND
        """ + FOLLOWED + " ORDER BY c.authored_at DESC,c.id DESC LIMIT :limit")
    List<CommitRow> findCommits(long workspaceId, long provider, Long[] users, Instant since, int limit);
}
