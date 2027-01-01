package de.tum.cit.aet.hephaestus.work.integrations.gitlab;

import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.AWAITED;
import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.CHANGES;
import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.CHANGE_COLUMNS;
import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.FOLLOWED;
import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.ISSUES;
import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.ISSUE_COLUMNS;
import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.ISSUE_LABELS;
import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.OWN;
import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.REVIEWS;
import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.SHOWN;

import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.AuthorRow;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabOwnWorkRows.CommitRow;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.MergeRequest;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * The lists of {@link GitLabOwnWork}. {@code users} are the developer's users on the server {@code provider}, and
 * {@code projects} those that give the developer the features that the query shows.
 */
@Transactional(readOnly = true)
interface GitLabOwnWorkRepository extends Repository<MergeRequest, Long> {
    String LATEST = " ORDER BY coalesce(w.updated_at,w.created_at) DESC NULLS LAST,w.id DESC LIMIT :limit";

    /** The newest {@code limit} rows from {@code since} on. */
    record Latest(Instant since, int limit) {}

    /** The notes {@code n} that the developer wrote. */
    String WRITTEN = " WHERE n.author_id=ANY(CAST(:users AS bigint[])) AND n.created_at>=:#{#latest.since()} AND ";

    String NOTE_COLUMNS = ",n.body,n.web_url AS note_url,n.created_at AS note_at,n.id AS note_id";

    /** As {@link GitLabOwnWorkRows#SHOWN}, with the projects whose issues the developer can read. */
    String ISSUE_SHOWN = " w.deleted_at IS NULL AND w.project_id=ANY(CAST(:issueProjects AS bigint[])) AND " + FOLLOWED;

    /** The columns of {@link GitLabOwnWorkRows#ISSUE_COLUMNS} and {@link GitLabOwnWorkRows#CHANGE_COLUMNS}. */
    interface WorkRow extends AuthorRow {
        long getId();

        boolean getChange();

        int getIid();

        @Nullable
        String getTitle();

        @Nullable
        String getWebUrl();

        long getProjectId();

        String getProject();

        @Nullable
        String getState();

        boolean getDraft();

        @Nullable
        Instant getCreatedAt();

        @Nullable
        Instant getUpdatedAt();

        @Nullable
        Instant getClosedAt();

        @Nullable
        Instant getMergedAt();
    }

    @NativeQuery("SELECT count(*)" + ISSUES + " WHERE w.state='opened' AND" + OWN + SHOWN)
    long countOpenIssues(long workspaceId, long provider, Long[] users, Long[] projects);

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
        WITH mine AS MATERIALIZED (SELECT w.* FROM gitlab.merge_request w JOIN gitlab.project p ON p.id=w.project_id
            WHERE
        """ + OWN + SHOWN + """
        ), readable AS (SELECT w.* FROM gitlab.merge_request w JOIN gitlab.project p ON p.id=w.project_id WHERE
        """ + SHOWN + """
        ) SELECT
            (SELECT count(*) FROM mine WHERE state IN ('opened','locked')) AS open,
            (SELECT count(*) FROM mine WHERE merged_at>:#{#weeks.weekAgo()} AND merged_at<=:#{#weeks.now()}) AS merged,
            (SELECT count(*) FROM mine WHERE merged_at>:#{#weeks.twoWeeksAgo()} AND merged_at<=:#{#weeks.weekAgo()}) AS merged_before,
            (SELECT count(*) FROM readable w JOIN
        """ + REVIEWS + """
                ON review.change_id=w.id WHERE review.reviewer_id=ANY(CAST(:users AS bigint[]))
                AND review.reviewed_at>:#{#weeks.weekAgo()} AND review.reviewed_at<=:#{#weeks.now()}) AS given,
            (SELECT count(*) FROM readable w JOIN
        """ + REVIEWS + """
                ON review.change_id=w.id WHERE review.reviewer_id=ANY(CAST(:users AS bigint[]))
                AND review.reviewed_at>:#{#weeks.twoWeeksAgo()} AND review.reviewed_at<=:#{#weeks.weekAgo()}) AS given_before,
            (SELECT count(*) FROM mine w JOIN
        """ + REVIEWS + """
                ON review.change_id=w.id WHERE review.reviewed_at>:#{#weeks.weekAgo()}
                AND review.reviewed_at<=:#{#weeks.now()}) AS received,
            (SELECT count(DISTINCT w.id) FROM readable w JOIN gitlab.reviewer r ON r.merge_request_id=w.id
                WHERE r.user_id=ANY(CAST(:users AS bigint[])) AND NOT w.draft AND w.state IN ('opened','locked') AND
        """ + AWAITED + """
            ) AS pending,
            (SELECT count(*) FROM mine w JOIN gitlab.discussion d ON d.merge_request_id=w.id
                WHERE w.state IN ('opened','locked') AND d.resolved IS NOT TRUE
                AND EXISTS (SELECT 1 FROM gitlab.note n WHERE n.discussion_id=d.id
                    AND (n.new_path IS NOT NULL OR n.old_path IS NOT NULL))) AS unresolved
        """)
    CountsRow countChanges(long workspaceId, long provider, Long[] users, Long[] projects, Weeks weeks);

    interface AssignedRow extends WorkRow {
        @Nullable
        String getMilestone();

        @Nullable
        Instant getDueOn();

        List<String> getLabels();
    }

    @NativeQuery("SELECT" + ISSUE_COLUMNS + ",m.title AS milestone,m.due_on," + ISSUE_LABELS + ISSUES + """
        LEFT JOIN gitlab.milestone m ON m.id=w.milestone_id
        WHERE w.state='opened' AND EXISTS (SELECT 1 FROM gitlab.issue_assignee assigned
            WHERE assigned.issue_id=w.id AND assigned.user_id=ANY(CAST(:users AS bigint[]))) AND
        """ + SHOWN
            + " ORDER BY w.created_at DESC,w.id DESC")
    List<AssignedRow> findAssignedIssues(long workspaceId, long provider, Long[] users, Long[] projects);

    @NativeQuery("SELECT" + CHANGE_COLUMNS + CHANGES + """
        WHERE NOT w.draft AND w.state IN ('opened','locked') AND EXISTS (SELECT 1 FROM gitlab.reviewer r
            WHERE r.merge_request_id=w.id AND r.user_id=ANY(CAST(:users AS bigint[])) AND
        """ + AWAITED + ") AND" + SHOWN + " ORDER BY w.created_at DESC")
    List<WorkRow> findRequestedReviews(long workspaceId, long provider, Long[] users, Long[] projects);

    interface RecentChangeRow extends WorkRow {
        @Nullable
        Integer getAdditions();

        @Nullable
        Integer getDeletions();

        @Nullable
        String getSourceBranch();
    }

    @NativeQuery("SELECT" + CHANGE_COLUMNS + ",w.additions,w.deletions,w.source_branch" + CHANGES + " WHERE" + OWN
            + SHOWN + LATEST)
    List<RecentChangeRow> findRecentChanges(long workspaceId, long provider, Long[] users, Long[] projects, int limit);

    interface RecentIssueRow extends WorkRow {
        List<String> getLabels();
    }

    @NativeQuery("SELECT" + ISSUE_COLUMNS + "," + ISSUE_LABELS + ISSUES + " WHERE" + OWN + SHOWN + LATEST)
    List<RecentIssueRow> findRecentIssues(long workspaceId, long provider, Long[] users, Long[] projects, int limit);

    @NativeQuery("SELECT" + CHANGE_COLUMNS + CHANGES
            + " WHERE (w.created_at>=:since OR w.merged_at>=:since OR w.closed_at>=:since) AND" + OWN + SHOWN
            + " ORDER BY coalesce(w.merged_at,w.closed_at,w.created_at) DESC,w.id DESC LIMIT :limit")
    List<WorkRow> findActiveChanges(
            long workspaceId, long provider, Long[] users, Long[] projects, Instant since, int limit);

    @NativeQuery("SELECT" + ISSUE_COLUMNS + ISSUES + " WHERE (w.created_at>=:since OR w.closed_at>=:since) AND" + OWN
            + SHOWN + " ORDER BY coalesce(w.closed_at,w.created_at) DESC,w.id DESC LIMIT :limit")
    List<WorkRow> findActiveIssues(
            long workspaceId, long provider, Long[] users, Long[] projects, Instant since, int limit);

    interface GivenReviewRow extends WorkRow {
        String getVerdict();

        @Nullable
        Instant getReviewedAt();

        @Nullable
        String getReviewUrl();
    }

    @NativeQuery("SELECT" + CHANGE_COLUMNS + ",review.verdict,review.reviewed_at,review.url AS review_url" + CHANGES
            + " JOIN " + REVIEWS + """
        ON review.change_id=w.id
        WHERE review.reviewer_id=ANY(CAST(:users AS bigint[])) AND review.reviewed_at>=:since
            AND (w.author_id IS NULL OR NOT w.author_id=ANY(CAST(:users AS bigint[]))) AND
        """ + SHOWN + " ORDER BY review.reviewed_at DESC,review.id DESC LIMIT :limit")
    List<GivenReviewRow> findGivenReviews(
            long workspaceId, long provider, Long[] users, Long[] projects, Instant since, int limit);

    interface WrittenNoteRow extends WorkRow {
        @Nullable
        String getBody();

        @Nullable
        String getNoteUrl();

        @Nullable
        Instant getNoteAt();
    }

    /** The notes on issues and those on merge requests that are not on the changes. */
    @NativeQuery("SELECT * FROM (SELECT" + CHANGE_COLUMNS + NOTE_COLUMNS + CHANGES
            + " JOIN gitlab.note n ON n.merge_request_id=w.id" + WRITTEN
            + "n.new_path IS NULL AND n.old_path IS NULL AND" + SHOWN + " UNION ALL SELECT" + ISSUE_COLUMNS
            + NOTE_COLUMNS + ISSUES + " JOIN gitlab.note n ON n.issue_id=w.id" + WRITTEN + ISSUE_SHOWN
            + ") found ORDER BY note_at DESC,note_id DESC LIMIT :#{#latest.limit()}")
    List<WrittenNoteRow> findWrittenNotes(
            long workspaceId, long provider, Long[] users, Long[] projects, Long[] issueProjects, Latest latest);

    interface CodeNoteRow extends WrittenNoteRow {
        String getPath();
    }

    @NativeQuery("SELECT" + CHANGE_COLUMNS + NOTE_COLUMNS + ",coalesce(n.new_path,n.old_path) AS path" + CHANGES
            + " JOIN gitlab.note n ON n.merge_request_id=w.id" + WRITTEN
            + "(n.new_path IS NOT NULL OR n.old_path IS NOT NULL) AND" + SHOWN
            + " ORDER BY n.created_at DESC,n.id DESC LIMIT :#{#latest.limit()}")
    List<CodeNoteRow> findCodeNotes(long workspaceId, long provider, Long[] users, Long[] projects, Latest latest);

    @NativeQuery("""
        SELECT p.path_with_namespace AS project,c.sha,c.message,c.html_url,c.authored_at
        FROM git_commit c JOIN gitlab.project p ON p.id=c.repository_id
        WHERE c.author_id=ANY(CAST(:users AS bigint[])) AND c.authored_at>=:since AND p.id=ANY(CAST(:projects AS bigint[])) AND
        """ + FOLLOWED + " ORDER BY c.authored_at DESC,c.id DESC LIMIT :limit")
    List<CommitRow> findCommits(
            long workspaceId, long provider, Long[] users, Long[] projects, Instant since, int limit);
}
