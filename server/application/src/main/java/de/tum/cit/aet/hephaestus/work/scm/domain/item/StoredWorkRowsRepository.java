package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ToolWorkRows.Work;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewcomment.PullRequestReviewCommentRepository;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** The queries of {@link StoredWorkRows}. */
public interface StoredWorkRowsRepository extends Repository<Issue, Long> {
    String ADMITTED = "Mirror rows are shared across workspaces; ToolWorkRows is asked only for admitted work";

    // Until a merge request was read whole, its zeros are not known.
    @WorkspaceAgnostic(ADMITTED)
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.work.scm.domain.item.ToolWorkRows$Work(
          r.id,r.providerId,r.nameWithOwner,r.htmlUrl,CAST(w.state AS String),w.body,w.createdAt,w.updatedAt,
          p.isDraft,p.reviewDecision,p.headRefName,p.baseRefName,p.headRefOid,p.baseRefOid,p.headCheckSha,p.headCheckState,
          p.headCheckRuns,p.headPipelineDetails,p.headCheckObservedAt,
          CASE WHEN p.readWholeAt IS NOT NULL OR p.commits>0 THEN p.changedFiles END,
          CASE WHEN p.readWholeAt IS NOT NULL OR p.commits>0 THEN p.additions END,
          CASE WHEN p.readWholeAt IS NOT NULL OR p.commits>0 THEN p.deletions END,
          CASE WHEN p.readWholeAt IS NOT NULL OR p.commits>0 THEN p.commits END,
          w.closedAt,p.mergedAt,p.mergeCommitSha,p.mergeable,CAST(p.mergeStateStatus AS String),
          ms.title,ms.htmlUrl,CAST(ms.state AS String),ms.dueOn)
        FROM Issue w JOIN w.repository r
        LEFT JOIN PullRequest p ON p.id=w.id
        LEFT JOIN w.author a
        LEFT JOIN w.milestone ms ON ms.providerId=r.providerId AND NOT ms.authoredTextErased
        WHERE w.id=:sourceId
          AND ((:type='PULL_REQUEST' AND p.id IS NOT NULL) OR (:type<>'PULL_REQUEST' AND p.id IS NULL))
          AND w.state IS NOT NULL AND w.deletedAt IS NULL
          AND NOT w.authoredTextErased AND NOT w.hiddenAsConfidential AND w.providerId=r.providerId
          AND (a.id IS NULL OR (a.providerId=r.providerId
              AND FUNCTION('person_identity_erased', a.providerId, CAST(a.nativeId AS String), '') = FALSE))
        """)
    Optional<Work> work(String type, long sourceId);

    record PersonRow(
            String role,
            long id,
            String login,
            @Nullable String name,
            @Nullable String avatar,
            @Nullable String url) {}

    // The tool names who closed work only for work that is closed now. A merge names who merged.
    @WorkspaceAgnostic(ADMITTED)
    @NativeQuery("""
        SELECT x.role,a.id,a.login,a.name,a.avatar_url,a.html_url
        FROM issue w
        JOIN LATERAL (
          SELECT 'AUTHOR' AS role, w.author_id AS user_id
          UNION ALL SELECT 'ASSIGNEE', ia.user_id FROM issue_assignee ia WHERE ia.issue_id=w.id
          UNION ALL SELECT 'MERGED_BY', w.merged_by_id WHERE w.merged_at IS NOT NULL
          UNION ALL SELECT 'CLOSED_BY', w.closed_by_id WHERE w.state='CLOSED' AND w.closed_at IS NOT NULL
        ) x ON x.user_id IS NOT NULL
        JOIN "user" a ON a.id=x.user_id AND a.provider_id=w.provider_id AND a.login IS NOT NULL
          AND NOT public.person_identity_erased(a.provider_id,CAST(a.native_id AS text),'')
        WHERE w.id=:sourceId AND w.issue_type=:type
        ORDER BY x.role,a.login,a.id
        """)
    List<PersonRow> people(String type, long sourceId);

    record LabelRow(long sourceId, long id, String name, String color) {}

    @WorkspaceAgnostic(ADMITTED)
    @NativeQuery("""
        SELECT w.id,l.id,l.name,l.color FROM issue w
        JOIN issue_label tag ON tag.issue_id=w.id JOIN label l ON l.id=tag.label_id
        WHERE w.id IN (:sourceIds) AND w.issue_type=:type
          AND l.repository_id=w.repository_id AND l.provider_id=w.provider_id AND l.name IS NOT NULL AND l.color IS NOT NULL
        ORDER BY l.name,l.id
        """)
    List<LabelRow> labels(String type, Collection<Long> sourceIds);

    record ReviewerRow(
            long sourceId,
            String standing,
            @Nullable Instant requestedAt,
            long id,
            String login,
            @Nullable String name,
            @Nullable String avatar,
            @Nullable String url,
            @Nullable Long byId,
            @Nullable String byLogin,
            @Nullable String byName,
            @Nullable String byAvatar,
            @Nullable String byUrl) {}

    // A verdict counts over a comment, and the latest over an earlier one. GitHub lists only the reviewers that it
    // waits for.
    // GitLab keeps each one listed and says where the review stands; where it said nothing, the stored review counts.
    @WorkspaceAgnostic(ADMITTED)
    @NativeQuery("""
        WITH review AS (
          SELECT DISTINCT ON (v.pull_request_id,v.author_id) v.pull_request_id AS work_id,v.author_id AS user_id,v.state
          FROM pull_request_review v JOIN issue w ON w.id=v.pull_request_id AND w.provider_id=v.provider_id
          WHERE v.pull_request_id IN (:sourceIds) AND NOT v.is_dismissed AND NOT v.authored_text_erased
            AND v.author_id IS NOT NULL AND v.state IN ('APPROVED','CHANGES_REQUESTED','COMMENTED')
          ORDER BY v.pull_request_id,v.author_id,(v.state<>'COMMENTED') DESC,v.submitted_at DESC NULLS FIRST,v.id DESC
        ), asked AS (
          SELECT q.pull_request_id AS work_id,q.user_id,q.review_state,q.requested_at,q.requested_by_id
          FROM pull_request_requested_reviewers q WHERE q.pull_request_id IN (:sourceIds)
        )
        SELECT w.id,
          CASE WHEN asked.user_id IS NULL THEN review.state
            WHEN asked.review_state='REVIEWED' THEN 'COMMENTED'
            WHEN asked.review_state='APPROVED' THEN 'APPROVED'
            WHEN asked.review_state='REQUESTED_CHANGES' THEN 'CHANGES_REQUESTED'
            WHEN asked.review_state IS NULL AND :keepsReviewersListed AND review.state IS NOT NULL THEN review.state
            ELSE 'REQUESTED' END,
          asked.requested_at,a.id,a.login,a.name,a.avatar_url,a.html_url,b.id,b.login,b.name,b.avatar_url,b.html_url
        FROM review FULL JOIN asked USING (work_id,user_id)
        JOIN issue w ON w.id=work_id
        JOIN "user" a ON a.id=user_id AND a.provider_id=w.provider_id AND a.type='USER' AND a.login IS NOT NULL
          AND a.id IS DISTINCT FROM w.author_id
          AND NOT public.person_identity_erased(a.provider_id,CAST(a.native_id AS text),'')
        LEFT JOIN "user" b ON b.id=asked.requested_by_id AND b.provider_id=w.provider_id
          AND NOT public.person_identity_erased(b.provider_id,CAST(b.native_id AS text),'')
        ORDER BY w.id,a.id
        """)
    List<ReviewerRow> reviewers(Collection<Long> sourceIds, boolean keepsReviewersListed);

    record TeamRow(
            long id,
            String name,
            @Nullable String slug,
            @Nullable Instant at,
            @Nullable Long byId,
            @Nullable String byLogin,
            @Nullable String byName,
            @Nullable String byAvatar,
            @Nullable String byUrl) {}

    @WorkspaceAgnostic(ADMITTED)
    @NativeQuery("""
        SELECT t.id,t.name,t.slug,q.requested_at,a.id,a.login,a.name,a.avatar_url,a.html_url
        FROM issue w JOIN pull_request_requested_team q ON q.pull_request_id=w.id
        JOIN team t ON t.id=q.team_id AND t.provider_id=w.provider_id AND t.organization_id IN (:organizations)
        LEFT JOIN "user" a ON a.id=q.requested_by_id AND a.provider_id=t.provider_id
          AND NOT public.person_identity_erased(a.provider_id,CAST(a.native_id AS text),'')
        WHERE w.id=:sourceId
        ORDER BY t.name,t.id
        """)
    List<TeamRow> requestedTeams(long sourceId, Collection<Long> organizations);

    record CommitRow(
            String sha,
            boolean erased,
            @Nullable Long id,
            @Nullable String login,
            @Nullable String name,
            @Nullable String avatar,
            @Nullable String url) {}

    // The mirror lists the commits. The stored commit names the account of the author and carries the erasure marks.
    @WorkspaceAgnostic(ADMITTED)
    @NativeQuery("""
        SELECT c.sha, c.authored_text_erased OR c.author_erased, a.id,a.login,a.name,a.avatar_url,a.html_url
        FROM issue w
        JOIN git_commit c ON c.repository_id=w.repository_id AND c.sha IN (:shas)
        LEFT JOIN "user" a ON a.id=c.author_id AND a.provider_id=w.provider_id AND a.login IS NOT NULL
          AND NOT c.author_erased
          AND NOT public.person_identity_erased(a.provider_id,CAST(a.native_id AS text),'')
        WHERE w.id=:sourceId
        """)
    List<CommitRow> commitAuthors(long sourceId, Collection<String> shas);

    record EventRow(
            String id,
            String kind,
            Instant at,
            @Nullable Long actorId,
            @Nullable String login,
            @Nullable String name,
            @Nullable String avatar,
            @Nullable String profile,
            @Nullable String body,
            @Nullable String path,
            @Nullable Integer line,
            @Nullable String threadId,
            @Nullable String decision,
            @Nullable String url) {}

    // A close and a merge are the ones that the work has now, so reopened work has none. Text of an erased person is
    // not here.
    @WorkspaceAgnostic(ADMITTED)
    @NativeQuery("""
        WITH work AS (
          SELECT w.*, CASE w.issue_type WHEN 'ISSUE' THEN 'issue' ELSE 'pull_request' END AS target,
            CASE w.issue_type WHEN 'ISSUE' THEN 'ISSUE' ELSE 'PULL_REQUEST' END AS prefix
          FROM issue w WHERE w.id=:sourceId AND w.issue_type=:type
        ), event AS (
          SELECT w.target,w.id,w.prefix||'_OPENED' AS kind,w.created_at AS at,w.author_id AS actor_id,NULL::text AS body,NULL::text AS path,
            NULL::integer AS line,NULL::text AS thread,NULL::text AS decision,NULL::text AS url FROM work w
          UNION ALL
          SELECT w.target,w.id,w.prefix||'_CLOSED',w.closed_at,w.closed_by_id,NULL,NULL,NULL,NULL,NULL,NULL FROM work w
          WHERE w.state='CLOSED' AND w.merged_at IS NULL
          UNION ALL
          SELECT w.target,w.id,'PULL_REQUEST_MERGED',w.merged_at,w.merged_by_id,NULL,NULL,NULL,NULL,NULL,NULL FROM work w
          UNION ALL
          SELECT 'issue_comment',c.id,'COMMENTED',c.created_at,c.author_id,c.body,NULL,NULL,NULL,NULL,c.html_url
          FROM work w JOIN issue_comment c ON c.issue_id=w.id AND c.provider_id=w.provider_id
          WHERE NOT c.authored_text_erased AND c.author_id IS NOT NULL
          UNION ALL
          SELECT 'review_comment',c.id,'CODE_COMMENTED',c.created_at,c.author_id,c.body,c.path,CASE WHEN c.line>0 THEN c.line END,
            COALESCE(thread.node_id,CAST(thread.id AS text)),NULL,c.html_url
          FROM work w JOIN pull_request_review_comment c ON c.pull_request_id=w.id AND c.provider_id=w.provider_id
          LEFT JOIN pull_request_review_thread thread ON thread.id=c.thread_id AND thread.pull_request_id=c.pull_request_id
            AND thread.provider_id=c.provider_id
          WHERE NOT c.authored_text_erased AND c.author_id IS NOT NULL AND\s""" + PullRequestReviewCommentRepository.SUBMITTED + """
          UNION ALL
          SELECT 'review',r.id,CASE r.state WHEN 'APPROVED' THEN 'REVIEW_APPROVED' WHEN 'CHANGES_REQUESTED' THEN 'REVIEW_CHANGES_REQUESTED'
              ELSE 'REVIEW_COMMENTED' END,
            r.submitted_at,r.author_id,r.body,NULL,NULL,NULL,CASE WHEN NOT r.is_dismissed THEN r.state END,r.html_url
          FROM work w JOIN pull_request_review r ON r.pull_request_id=w.id AND r.provider_id=w.provider_id
          WHERE NOT r.authored_text_erased AND r.author_id IS NOT NULL
            AND r.state IN ('APPROVED','CHANGES_REQUESTED','COMMENTED','DISMISSED')
        )
        SELECT e.target||':'||e.id,e.kind,e.at,a.id,a.login,a.name,a.avatar_url,a.html_url,e.body,e.path,e.line,e.thread,e.decision,e.url
        FROM event e JOIN work w ON true
        LEFT JOIN "user" a ON a.id=e.actor_id AND a.provider_id=w.provider_id
          AND NOT public.person_identity_erased(a.provider_id,CAST(a.native_id AS text),'')
        WHERE e.at IS NOT NULL AND (a.id IS NOT NULL OR e.target IN ('issue','pull_request'))
        ORDER BY e.at DESC,e.target DESC,e.id DESC,e.kind DESC LIMIT :maximum
        """)
    List<EventRow> history(String type, long sourceId, int maximum);

    record ReplyRow(
            String threadId,
            @Nullable Boolean resolved,
            @Nullable Boolean outdated,
            long id,
            Instant at,
            String body,
            @Nullable String url,
            long authorId,
            String login,
            @Nullable String name,
            @Nullable String avatar,
            @Nullable String profile,
            boolean root,
            @Nullable String path,
            @Nullable String side,
            @Nullable String startSide,
            @Nullable String sha,
            @Nullable Integer line,
            @Nullable Integer startLine,
            @Nullable String originalSha,
            @Nullable Integer originalLine,
            @Nullable Integer originalStartLine) {}

    @WorkspaceAgnostic(ADMITTED)
    @NativeQuery("""
        SELECT COALESCE(t.node_id,CAST(t.id AS text)), CASE t.state WHEN 'RESOLVED' THEN true WHEN 'UNRESOLVED' THEN false END, t.outdated,
               c.id, c.created_at, c.body, c.html_url,
               a.id,a.login,a.name,a.avatar_url,a.html_url,
               CASE WHEN t.root_comment_id IS NULL THEN c.in_reply_to_id IS NULL ELSE t.root_comment_id=c.id END,
               c.path,c.side,c.start_side,c.commit_id,c.line,c.start_line,c.original_commit_id,c.original_line,c.original_start_line
        FROM issue w
        JOIN pull_request_review_comment c ON c.pull_request_id=w.id AND c.provider_id=w.provider_id AND NOT c.authored_text_erased
        JOIN pull_request_review_thread t ON t.id=c.thread_id AND t.pull_request_id=w.id AND t.provider_id=w.provider_id
        JOIN "user" a ON a.id=c.author_id AND a.provider_id=w.provider_id
        WHERE w.id=:sourceId AND c.created_at IS NOT NULL AND c.body IS NOT NULL AND a.login IS NOT NULL
          AND NOT public.person_identity_erased(a.provider_id,CAST(a.native_id AS text),'')
          AND\s""" + PullRequestReviewCommentRepository.SUBMITTED + """
        ORDER BY c.created_at DESC,c.id DESC LIMIT :maximum
        """)
    List<ReplyRow> replies(long sourceId, int maximum);
}
