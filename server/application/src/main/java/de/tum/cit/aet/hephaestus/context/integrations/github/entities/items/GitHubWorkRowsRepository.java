package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.Issue;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

/** The queries of {@link GitHubWorkRows} and {@link GitHubWorkHistory}. */
@Transactional(readOnly = true)
interface GitHubWorkRowsRepository extends Repository<PullRequest, Long> {
    /** The comment {@code c} in the code belongs to a submitted review of its own pull request. */
    String SUBMITTED = """
             EXISTS (SELECT 1 FROM github.review linked WHERE linked.id=c.review_id
                AND linked.server_id=c.server_id AND linked.pull_request_id=c.pull_request_id
                AND linked.state NOT IN ('PENDING','UNKNOWN'))
            """;

    /** The issue or the pull request of this id. */
    String WORK = """
        WITH work AS (
          SELECT id,'ISSUE' AS type,'issue' AS target,author_id,closed_by_id,CAST(NULL AS bigint) AS merged_by_id,state,
            created_at,closed_at,CAST(NULL AS timestamptz) AS merged_at
          FROM github.issue WHERE id=:sourceId AND :type='ISSUE'
          UNION ALL
          SELECT id,'PULL_REQUEST','pull_request',author_id,closed_by_id,merged_by_id,state,created_at,closed_at,merged_at
          FROM github.pull_request WHERE id=:sourceId AND :type='PULL_REQUEST'
        )
        """;

    /** The person {@code a} is not erased. */
    String KNOWN = " NOT public.person_identity_erased(a.server_id,a.provider_user_key,'') ";

    String ACCOUNT = " a.id AS user_id,a.login,a.name AS user_name,a.avatar_url,a.html_url AS profile ";

    /** Who asked for a review. */
    String BY =
            " b.id AS by_id,b.login AS by_login,b.name AS by_name,b.avatar_url AS by_avatar,b.html_url AS by_profile ";

    String ASKED_BY = """
         LEFT JOIN provider_user b ON b.id=q.requested_by_id AND b.server_id=w.server_id
           AND NOT public.person_identity_erased(b.server_id,b.provider_user_key,'')
        """;

    interface AccountRow {
        @Nullable
        Long getUserId();

        @Nullable
        String getLogin();

        @Nullable
        String getUserName();

        @Nullable
        String getAvatarUrl();

        @Nullable
        String getProfile();
    }

    interface AskedByRow {
        @Nullable
        Long getById();

        @Nullable
        String getByLogin();

        @Nullable
        String getByName();

        @Nullable
        String getByAvatar();

        @Nullable
        String getByProfile();
    }

    @WorkspaceAgnostic("ToolWorkRows is asked only for work that the reader may open")
    @NativeQuery("""
        SELECT EXISTS (SELECT 1 FROM (
            SELECT id,author_id,state,deleted_at,authored_text_erased FROM github.issue WHERE :type='ISSUE'
            UNION ALL
            SELECT id,author_id,state,deleted_at,authored_text_erased FROM github.pull_request
              WHERE :type='PULL_REQUEST') w
          LEFT JOIN provider_user a ON a.id=w.author_id
          WHERE w.id=:sourceId AND w.state IS NOT NULL AND w.deleted_at IS NULL AND NOT w.authored_text_erased
            AND (a.id IS NULL OR
        """ + KNOWN + "))")
    boolean isShown(String type, long sourceId);

    @Query("""
        SELECT p FROM PullRequest p JOIN FETCH p.repository LEFT JOIN FETCH p.milestone
        WHERE p.id IN :ids AND p.deletedAt IS NULL AND NOT p.authoredTextErased
          AND EXISTS (SELECT 1 FROM Item admitted JOIN ItemConnection copy
            ON copy.id.workspaceId=admitted.workspaceId AND copy.id.itemId=admitted.id
            WHERE admitted.workspaceId=:workspaceId AND admitted.removedAt IS NULL
            AND admitted.sourceTool='GITHUB' AND admitted.kind=:kind AND admitted.serverId=p.serverId
            AND admitted.nativeNumber=p.nativeId)
        """)
    List<PullRequest> findListedChanges(long workspaceId, ItemKind kind, Collection<Long> ids);

    @Query("""
        SELECT i FROM Issue i JOIN FETCH i.repository LEFT JOIN FETCH i.milestone
        WHERE i.id IN :ids AND i.deletedAt IS NULL AND NOT i.authoredTextErased
          AND EXISTS (SELECT 1 FROM Item admitted JOIN ItemConnection copy
            ON copy.id.workspaceId=admitted.workspaceId AND copy.id.itemId=admitted.id
            WHERE admitted.workspaceId=:workspaceId AND admitted.removedAt IS NULL
            AND admitted.sourceTool='GITHUB' AND admitted.kind=:kind AND admitted.serverId=i.serverId
            AND admitted.nativeNumber=i.nativeId)
        """)
    List<Issue> findListedIssues(long workspaceId, ItemKind kind, Collection<Long> ids);

    interface PersonRow extends AccountRow {
        String getRole();
    }

    @WorkspaceAgnostic("ToolWorkRows is asked only for work that the reader may open")
    // GitHub names who closed work only for work that is closed now. A merge names who merged.
    @NativeQuery(WORK + "SELECT x.role," + ACCOUNT + """
        FROM work w JOIN LATERAL (
          SELECT 'AUTHOR' AS role,w.author_id AS user_id
          UNION ALL SELECT 'ASSIGNEE',i.user_id FROM github.issue_assignee i
            WHERE i.issue_id=w.id AND w.type='ISSUE'
          UNION ALL SELECT 'ASSIGNEE',p.user_id FROM github.pull_request_assignee p
            WHERE p.pull_request_id=w.id AND w.type='PULL_REQUEST'
          UNION ALL SELECT 'MERGED_BY',w.merged_by_id WHERE w.merged_at IS NOT NULL
          UNION ALL SELECT 'CLOSED_BY',w.closed_by_id WHERE w.state='CLOSED' AND w.closed_at IS NOT NULL
        ) x ON x.user_id IS NOT NULL
        JOIN provider_user a ON a.id=x.user_id AND a.login IS NOT NULL AND
        """ + KNOWN + "ORDER BY x.role,a.login,a.id")
    List<PersonRow> people(String type, long sourceId);

    interface LabelRow {
        long getWorkId();

        long getId();

        String getName();

        String getColor();
    }

    @WorkspaceAgnostic("ToolWorkRows is asked only for work that the reader may open")
    @NativeQuery("""
        SELECT tag.issue_id AS work_id,l.id,l.name,l.color
        FROM github.issue_label tag JOIN github.label l ON l.id=tag.label_id
        WHERE tag.issue_id IN (:sourceIds) AND l.name IS NOT NULL AND l.color IS NOT NULL ORDER BY l.name,l.id
        """)
    List<LabelRow> issueLabels(Collection<Long> sourceIds);

    @WorkspaceAgnostic("ToolWorkRows is asked only for work that the reader may open")
    @NativeQuery("""
        SELECT tag.pull_request_id AS work_id,l.id,l.name,l.color
        FROM github.pull_request_label tag JOIN github.label l ON l.id=tag.label_id
        WHERE tag.pull_request_id IN (:sourceIds) AND l.name IS NOT NULL AND l.color IS NOT NULL ORDER BY l.name,l.id
        """)
    List<LabelRow> changeLabels(Collection<Long> sourceIds);

    interface ReviewerRow extends AccountRow, AskedByRow {
        long getWorkId();

        String getStanding();

        @Nullable
        Instant getRequestedAt();
    }

    @WorkspaceAgnostic("ToolWorkRows is asked only for work that the reader may open")
    // GitHub lists only the reviewers that it waits for. A verdict counts over a comment, and the latest over an
    // earlier one.
    @NativeQuery("""
        WITH reviewed AS (
          SELECT DISTINCT ON (v.pull_request_id,v.author_id) v.pull_request_id,v.author_id AS user_id,v.state
          FROM github.review v
          WHERE v.pull_request_id IN (:sourceIds) AND NOT v.is_dismissed AND NOT v.authored_text_erased
            AND v.author_id IS NOT NULL AND v.state IN ('APPROVED','CHANGES_REQUESTED','COMMENTED')
          ORDER BY v.pull_request_id,v.author_id,(v.state<>'COMMENTED') DESC,v.submitted_at DESC NULLS FIRST,v.id DESC
        ), asked AS (
          SELECT * FROM github.requested_reviewer WHERE pull_request_id IN (:sourceIds)
        )
        SELECT w.id AS work_id,CASE WHEN q.user_id IS NULL THEN v.state ELSE 'REQUESTED' END AS standing,q.requested_at,
        """ + ACCOUNT + "," + BY + """
        FROM reviewed v FULL JOIN asked q USING (pull_request_id,user_id)
        JOIN github.pull_request w ON w.id=pull_request_id
        JOIN provider_user a ON a.id=user_id AND a.type='USER' AND a.login IS NOT NULL AND a.id IS DISTINCT FROM w.author_id AND
        """ + KNOWN + ASKED_BY + "ORDER BY w.id,a.id")
    List<ReviewerRow> reviewers(Collection<Long> sourceIds);

    interface TeamRow extends AskedByRow {
        long getId();

        String getName();

        String getSlug();

        @Nullable
        Instant getRequestedAt();
    }

    @WorkspaceAgnostic("ToolWorkRows is asked only for work that the reader may open")
    @NativeQuery("SELECT t.id,t.name,t.slug,q.requested_at," + BY + """
        FROM github.pull_request w JOIN github.requested_team q ON q.pull_request_id=w.id
        JOIN github.team t ON t.id=q.team_id AND t.organization_id IN (:organizations)
        """ + ASKED_BY
            + "WHERE w.id=:sourceId ORDER BY t.name,t.id")
    List<TeamRow> requestedTeams(long sourceId, Collection<Long> organizations);

    interface CommitRow extends AccountRow {
        String getSha();

        boolean getErased();
    }

    @WorkspaceAgnostic("ToolWorkRows is asked only for work that the reader may open")
    @NativeQuery("SELECT c.sha,c.text_erased OR coalesce(ga.erased, false) AS erased," + ACCOUNT + """
        FROM github.pull_request w JOIN git.commit c ON c.repository_id=w.repository_id AND c.sha IN (:shas)
        LEFT JOIN git.commit_actor ca ON ca.commit_id=c.id AND ca.role='AUTHOR'
        LEFT JOIN git.actor ga ON ga.id=ca.actor_id
        LEFT JOIN git.actor_account aa ON aa.actor_id=ga.id AND aa.until IS NULL
        LEFT JOIN provider_user a ON a.id=aa.user_id AND a.server_id=w.server_id AND a.login IS NOT NULL
          AND NOT ga.erased AND
        """ + KNOWN
            + "WHERE w.id=:sourceId")
    List<CommitRow> commitAuthors(long sourceId, Collection<String> shas);

    interface EventRow extends AccountRow {
        String getEventId();

        String getKind();

        Instant getAt();

        @Nullable
        String getBody();

        @Nullable
        String getPath();

        @Nullable
        Integer getLine();

        @Nullable
        String getThread();

        @Nullable
        String getDecision();

        @Nullable
        String getUrl();
    }

    @WorkspaceAgnostic("ToolWorkRows is asked only for work that the reader may open")
    // A close and a merge are the ones that the work has now, so reopened work has none.
    @NativeQuery(
            WORK + """
        ,event AS (
          SELECT w.target,w.id,w.type||'_OPENED' AS kind,w.created_at AS at,w.author_id AS actor_id,
            CAST(NULL AS text) AS body,CAST(NULL AS text) AS path,CAST(NULL AS integer) AS line,
            CAST(NULL AS text) AS thread,CAST(NULL AS text) AS decision,CAST(NULL AS text) AS url
          FROM work w
          UNION ALL
          SELECT w.target,w.id,w.type||'_CLOSED',w.closed_at,w.closed_by_id,NULL,NULL,NULL,NULL,NULL,NULL
          FROM work w WHERE w.state='CLOSED' AND w.merged_at IS NULL
          UNION ALL
          SELECT w.target,w.id,'PULL_REQUEST_MERGED',w.merged_at,w.merged_by_id,NULL,NULL,NULL,NULL,NULL,NULL
          FROM work w WHERE w.type='PULL_REQUEST'
          UNION ALL
          SELECT 'issue_comment',c.id,'COMMENTED',c.created_at,c.author_id,c.body,NULL,NULL,NULL,NULL,c.html_url
          FROM work w JOIN github.comment c ON (w.type='ISSUE' AND c.issue_id=w.id)
            OR (w.type='PULL_REQUEST' AND c.pull_request_id=w.id)
          WHERE NOT c.authored_text_erased AND c.author_id IS NOT NULL
          UNION ALL
          SELECT 'review_comment',c.id,'CODE_COMMENTED',c.created_at,c.author_id,c.body,c.path,
            CASE WHEN c.line>0 THEN c.line END,COALESCE(t.node_id,CAST(t.id AS text)),NULL,c.html_url
          FROM work w JOIN github.review_comment c ON c.pull_request_id=w.id AND w.type='PULL_REQUEST'
          LEFT JOIN github.review_thread t ON t.id=c.thread_id
          WHERE NOT c.authored_text_erased AND c.author_id IS NOT NULL AND
        """ + SUBMITTED + """
          UNION ALL
          SELECT 'review',v.id,CASE v.state WHEN 'APPROVED' THEN 'REVIEW_APPROVED'
              WHEN 'CHANGES_REQUESTED' THEN 'REVIEW_CHANGES_REQUESTED' ELSE 'REVIEW_COMMENTED' END,
            v.submitted_at,v.author_id,v.body,NULL,NULL,NULL,CASE WHEN NOT v.is_dismissed THEN v.state END,v.html_url
          FROM work w JOIN github.review v ON v.pull_request_id=w.id AND w.type='PULL_REQUEST'
          WHERE NOT v.authored_text_erased AND v.author_id IS NOT NULL
            AND v.state IN ('APPROVED','CHANGES_REQUESTED','COMMENTED','DISMISSED')
        )
        SELECT e.target||':'||e.id AS event_id,e.kind,e.at,e.body,e.path,e.line,e.thread,e.decision,e.url,
        """ + ACCOUNT + " FROM event e LEFT JOIN provider_user a ON a.id=e.actor_id AND"
                    + KNOWN + """
        WHERE e.at IS NOT NULL AND (a.id IS NOT NULL OR e.target IN ('issue','pull_request'))
        ORDER BY e.at DESC,e.target DESC,e.id DESC,e.kind DESC LIMIT :maximum OFFSET :offset
        """)
    List<EventRow> history(String type, long sourceId, int offset, int maximum);

    interface ReplyRow extends AccountRow {
        @Nullable
        String getThread();

        @Nullable
        Boolean getResolved();

        @Nullable
        Boolean getOutdated();

        long getId();

        Instant getCreatedAt();

        String getBody();

        @Nullable
        String getHtmlUrl();

        boolean getRoot();

        String getPath();

        @Nullable
        String getSide();

        @Nullable
        String getStartSide();

        @Nullable
        String getCommitId();

        @Nullable
        Integer getLine();

        @Nullable
        Integer getStartLine();

        @Nullable
        String getOriginalCommitId();

        @Nullable
        Integer getOriginalLine();

        @Nullable
        Integer getOriginalStartLine();
    }

    @WorkspaceAgnostic("ToolWorkRows is asked only for work that the reader may open")
    @NativeQuery("""
        SELECT COALESCE(t.node_id,CAST(t.id AS text)) AS thread,
          CASE t.state WHEN 'RESOLVED' THEN true WHEN 'UNRESOLVED' THEN false END AS resolved,t.outdated,
          c.id,c.created_at,c.body,c.html_url,
          CASE WHEN t.root_comment_id IS NULL THEN c.in_reply_to_id IS NULL ELSE t.root_comment_id=c.id END AS root,
          c.path,c.side,c.start_side,c.commit_id,NULLIF(c.line,0) AS line,NULLIF(c.start_line,0) AS start_line,
          c.original_commit_id,NULLIF(c.original_line,0) AS original_line,
          NULLIF(c.original_start_line,0) AS original_start_line,
        """ + ACCOUNT + """
        FROM github.review_comment c JOIN github.review_thread t ON t.id=c.thread_id
        JOIN provider_user a ON a.id=c.author_id AND a.login IS NOT NULL AND
        """ + KNOWN + """
        WHERE c.pull_request_id=:sourceId AND NOT c.authored_text_erased AND c.created_at IS NOT NULL
          AND c.body IS NOT NULL AND
        """ + SUBMITTED + "ORDER BY c.created_at DESC,c.id DESC LIMIT :maximum")
    List<ReplyRow> replies(long sourceId, int maximum);
}
