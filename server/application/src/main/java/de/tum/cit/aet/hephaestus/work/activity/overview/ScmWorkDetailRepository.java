package de.tum.cit.aet.hephaestus.work.activity.overview;

import de.tum.cit.aet.hephaestus.work.item.Item;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.milestone.Milestone;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.CheckState;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.HeadCheckRuns;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.HeadPipelineDetails;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.MergeStateStatus;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.ReviewDecision;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewcomment.PullRequestReviewCommentRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

interface ScmWorkDetailRepository extends Repository<Item, Long> {
    record Work(
            long repositoryId,
            long providerId,
            String path,
            @Nullable String url,
            Issue.State state,
            @Nullable String body,
            @Nullable Instant createdAt,
            @Nullable Instant updatedAt,
            @Nullable Boolean draft,
            @Nullable ReviewDecision decision,
            @Nullable String head,
            @Nullable String base,
            @Nullable String sha,
            @Nullable String baseSha,
            @Nullable String checked,
            @Nullable CheckState checks,
            @Nullable HeadCheckRuns runs,
            @Nullable HeadPipelineDetails pipeline,
            @Nullable Instant checksAt,
            @Nullable Integer changedFiles,
            @Nullable Integer additions,
            @Nullable Integer deletions,
            @Nullable Integer commits,
            @Nullable Instant closedAt,
            @Nullable Instant mergedAt,
            @Nullable String mergeCommitSha,
            @Nullable Boolean mergeable,
            @Nullable MergeStateStatus mergeStateStatus,
            @Nullable String milestone,
            @Nullable String milestoneUrl,
            Milestone.@Nullable State milestoneState,
            @Nullable Instant milestoneDueOn,
            @Nullable Long authorId,
            @Nullable String login,
            @Nullable String name,
            @Nullable String avatar,
            @Nullable String profile) {
        @Nullable
        CheckState currentChecks() {
            if (sha == null || !sha.equals(checked) || checks == null) return null;
            return runs != null && sha.equals(runs.sha()) ? runs.effectiveState(checks) : checks;
        }
    }

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.work.activity.overview.ScmWorkDetailRepository$Work(
          r.id,r.providerId,r.nameWithOwner,r.htmlUrl,w.state,w.body,w.createdAt,w.updatedAt,
          p.isDraft,p.reviewDecision,p.headRefName,p.baseRefName,p.headRefOid,p.baseRefOid,p.headCheckSha,p.headCheckState,
          p.headCheckRuns,p.headPipelineDetails,p.headCheckObservedAt,
          CASE WHEN p.readWholeAt IS NOT NULL OR p.commits>0 THEN p.changedFiles END,
          CASE WHEN p.readWholeAt IS NOT NULL OR p.commits>0 THEN p.additions END,
          CASE WHEN p.readWholeAt IS NOT NULL OR p.commits>0 THEN p.deletions END,
          CASE WHEN p.readWholeAt IS NOT NULL OR p.commits>0 THEN p.commits END,
          w.closedAt,p.mergedAt,p.mergeCommitSha,p.mergeable,p.mergeStateStatus,
          ms.title,ms.htmlUrl,ms.state,ms.dueOn,a.id,a.login,a.name,a.avatarUrl,a.htmlUrl)
        FROM Item i JOIN Issue w ON w.id=i.sourceId JOIN w.repository r
        LEFT JOIN PullRequest p ON p.id=w.id
        LEFT JOIN w.author a ON a.providerId=r.providerId
        LEFT JOIN w.milestone ms ON ms.providerId=r.providerId AND NOT ms.authoredTextErased
        WHERE i.workspaceId=:workspaceId AND i.id=:itemId AND i.connectionId=:connectionId
          AND i.sourceId=:sourceId AND i.removedAt IS NULL AND w.state IS NOT NULL AND w.deletedAt IS NULL
          AND NOT w.authoredTextErased AND NOT w.hiddenAsConfidential AND w.providerId=r.providerId
          AND (w.author IS NULL OR (a.id IS NOT NULL
              AND FUNCTION('person_identity_erased', a.providerId, CAST(a.nativeId AS String), '') = FALSE))
        """)
    Optional<Work> work(long workspaceId, long itemId, long connectionId, long sourceId);

    @Query("""
        SELECT p.id AS pullRequestId, a AS reviewer, review.state AS state, review.submittedAt AS submittedAt, review.id AS id
        FROM Item i JOIN PullRequest p ON p.id=i.sourceId JOIN PullRequestReview review ON review.pullRequest=p JOIN review.author a
        WHERE i.workspaceId=:workspaceId AND i.id IN :itemIds AND i.connectionId IN :connectionIds AND i.removedAt IS NULL
        AND review.providerId=p.providerId AND a.providerId=p.providerId AND NOT review.authoredTextErased
        AND (p.author IS NULL OR a<>p.author) AND a.type=:userType
        AND FUNCTION('person_identity_erased', a.providerId, CAST(a.nativeId AS String), '') = FALSE
        AND
        """ + PullRequestReview.STANDING)
    List<WorkItemQueryRepository.StandingReview> reviews(
            long workspaceId, List<Long> itemIds, List<Long> connectionIds, User.Type userType);

    @Query("""
        SELECT p.id AS pullRequestId, a AS reviewer, request.reviewState AS reviewState, request.requestedAt AS requestedAt, asker AS requestedBy
        FROM Item i JOIN PullRequest p ON p.id=i.sourceId JOIN RequestedReviewer request ON request.pullRequest=p JOIN request.user a
        LEFT JOIN request.requestedBy asker ON asker.providerId=p.providerId
            AND FUNCTION('person_identity_erased', asker.providerId, CAST(asker.nativeId AS String), '') = FALSE
        WHERE i.workspaceId=:workspaceId AND i.id IN :itemIds AND i.connectionId IN :connectionIds AND i.removedAt IS NULL
        AND a.providerId=p.providerId AND (p.author IS NULL OR a<>p.author) AND a.type=:userType
        AND FUNCTION('person_identity_erased', a.providerId, CAST(a.nativeId AS String), '') = FALSE
        """)
    List<WorkItemQueryRepository.ReviewRequest> requests(
            long workspaceId, List<Long> itemIds, List<Long> connectionIds, User.Type userType);

    record TeamRequest(
            long id,
            String name,
            @Nullable String slug,
            @Nullable Instant at,
            @Nullable Long askerId,
            @Nullable String login,
            @Nullable String askerName,
            @Nullable String avatar,
            @Nullable String profile) {}

    @NativeQuery("""
        WITH RECURSIVE hidden AS (
            SELECT team_id FROM workspace_team_settings WHERE workspace_id=:workspaceId AND hidden
            UNION
            SELECT t.id FROM team t JOIN hidden h ON t.parent_id=h.team_id
        )
        SELECT t.id,t.name,t.slug,r.requested_at,a.id,a.login,a.name,a.avatar_url,a.html_url
        FROM item i
        JOIN pull_request_requested_team r ON r.pull_request_id=i.source_id
        JOIN team t ON t.id=r.team_id AND t.provider_id=:providerId
        JOIN workspace_organization link ON link.workspace_id=i.workspace_id AND link.connection_id=:connectionId
            AND link.organization_id=t.organization_id
        LEFT JOIN "user" a ON a.id=r.requested_by_id AND a.provider_id=t.provider_id
            AND NOT public.person_identity_erased(a.provider_id,CAST(a.native_id AS text),'')
        WHERE i.workspace_id=:workspaceId AND i.id=:itemId AND EXISTS (SELECT FROM item_reader r WHERE r.item_id=i.id AND r.connection_id=:connectionId AND r.ended_at IS NULL)
            AND i.removed_at IS NULL AND t.id NOT IN (SELECT team_id FROM hidden)
        ORDER BY t.name,t.id
        """)
    List<TeamRequest> requestedTeams(long workspaceId, long itemId, long connectionId, long providerId);

    record Actor(
            String role,
            long id,
            String login,
            @Nullable String name,
            @Nullable String avatar,
            @Nullable String profile) {
        static final String ASSIGNEE = "ASSIGNEE";
        static final String MERGED_BY = "MERGED_BY";
        static final String CLOSED_BY = "CLOSED_BY";
    }

    // The tool names who closed work only for work that is closed now. A merge names who merged.
    @NativeQuery("""
        SELECT x.role,a.id,a.login,a.name,a.avatar_url,a.html_url
        FROM item i JOIN issue w ON w.id=i.source_id
        JOIN LATERAL (
          SELECT 'ASSIGNEE' AS role, ia.user_id FROM issue_assignee ia WHERE ia.issue_id=w.id
          UNION ALL SELECT 'MERGED_BY', w.merged_by_id WHERE w.merged_at IS NOT NULL
          UNION ALL SELECT 'CLOSED_BY', w.closed_by_id WHERE w.state='CLOSED' AND w.closed_at IS NOT NULL
        ) x ON x.user_id IS NOT NULL
        JOIN "user" a ON a.id=x.user_id AND a.provider_id=w.provider_id AND a.login IS NOT NULL
          AND NOT public.person_identity_erased(a.provider_id,CAST(a.native_id AS text),'')
        WHERE i.workspace_id=:workspaceId AND i.id=:itemId AND EXISTS (SELECT FROM item_reader r WHERE r.item_id=i.id AND r.connection_id=:connectionId AND r.ended_at IS NULL)
          AND i.source_id=:sourceId AND i.removed_at IS NULL
        ORDER BY x.role,a.login,a.id
        """)
    List<Actor> actors(long workspaceId, long itemId, long connectionId, long sourceId);

    record CommitAuthor(
            String sha,
            boolean erased,
            @Nullable Long id,
            @Nullable String login,
            @Nullable String name,
            @Nullable String avatar,
            @Nullable String profile) {}

    // The mirror lists the commits. The stored commit names the account of the author and carries the erasure marks.
    @NativeQuery("""
        SELECT c.sha, c.authored_text_erased OR c.author_erased, a.id,a.login,a.name,a.avatar_url,a.html_url
        FROM item i JOIN issue w ON w.id=i.source_id
        JOIN git_commit c ON c.repository_id=w.repository_id AND c.sha IN (:shas)
        LEFT JOIN "user" a ON a.id=c.author_id AND a.provider_id=w.provider_id AND a.login IS NOT NULL
          AND NOT c.author_erased
          AND NOT public.person_identity_erased(a.provider_id,CAST(a.native_id AS text),'')
        WHERE i.workspace_id=:workspaceId AND i.id=:itemId AND EXISTS (SELECT FROM item_reader r WHERE r.item_id=i.id AND r.connection_id=:connectionId AND r.ended_at IS NULL)
          AND i.source_id=:sourceId AND i.removed_at IS NULL
        """)
    List<CommitAuthor> commitAuthors(
            long workspaceId, long itemId, long connectionId, long sourceId, Collection<String> shas);

    record Tag(long itemId, long id, String name, String color) {}

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.work.activity.overview.ScmWorkDetailRepository$Tag(i.id,l.id,l.name,l.color)
        FROM Item i JOIN Issue w ON w.id=i.sourceId JOIN w.labels l
        WHERE i.workspaceId=:workspaceId AND i.id IN :itemIds AND i.connectionId IN :connectionIds AND i.removedAt IS NULL
          AND l.repository.id=w.repository.id AND l.providerId=w.providerId AND l.name IS NOT NULL AND l.color IS NOT NULL
        ORDER BY l.name,l.id
        """)
    List<Tag> labels(long workspaceId, List<Long> itemIds, List<Long> connectionIds);

    record Event(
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
            @Nullable String url,
            long total) {}

    // A close and a merge credit the author in the ledger. Only a dated merge or close identifies its operator.
    @NativeQuery("""
        WITH targets AS (
          SELECT w.id, CASE w.issue_type WHEN 'ISSUE' THEN 'issue' ELSE 'pull_request' END AS target,
                 w.author_id, NULL::text AS body,NULL::text AS path,NULL::integer AS line,NULL::text AS thread,NULL::text AS decision,NULL::text AS url
          FROM issue w WHERE w.id=:sourceId
          UNION ALL
          SELECT c.id,'issue_comment',c.author_id,c.body,NULL,NULL,NULL,NULL,c.html_url FROM issue_comment c
          WHERE c.issue_id=:sourceId AND c.provider_id=:providerId AND NOT c.authored_text_erased
          UNION ALL
          SELECT c.id,'review_comment',c.author_id,c.body,c.path,CASE WHEN c.line>0 THEN c.line END,COALESCE(thread.node_id,CAST(thread.id AS text)),NULL,c.html_url FROM pull_request_review_comment c
          LEFT JOIN pull_request_review_thread thread ON thread.id=c.thread_id AND thread.pull_request_id=c.pull_request_id AND thread.provider_id=c.provider_id
          WHERE c.pull_request_id=:sourceId AND c.provider_id=:providerId AND NOT c.authored_text_erased
            AND\s""" + PullRequestReviewCommentRepository.SUBMITTED + """
          UNION ALL
          SELECT r.id,'review',r.author_id,r.body,NULL,NULL,NULL,CASE WHEN NOT r.is_dismissed THEN r.state END,r.html_url FROM pull_request_review r
          WHERE r.pull_request_id=:sourceId AND r.provider_id=:providerId AND NOT r.authored_text_erased
            AND r.state <> 'PENDING'
        )
        SELECT t.target||':'||t.id,e.event_type,e.occurred_at,actor.id,actor.login,actor.name,actor.avatar_url,actor.html_url,
               t.body,t.path,t.line,t.thread,t.decision,t.url,count(*) OVER ()
        FROM targets t JOIN activity_event e ON e.target_type=t.target AND e.target_id=t.id AND e.actor_id=t.author_id
        JOIN issue w ON w.id=:sourceId AND w.repository_id=e.repository_id AND w.provider_id=:providerId
        JOIN "user" credited ON credited.id=e.actor_id AND credited.provider_id=:providerId
          AND NOT public.person_identity_erased(credited.provider_id,CAST(credited.native_id AS text),'')
        LEFT JOIN "user" actor ON actor.provider_id=:providerId AND actor.id=CASE
          WHEN e.event_type IN ('PULL_REQUEST_CLOSED','ISSUE_CLOSED') THEN
            CASE WHEN date_trunc('second',w.closed_at)=date_trunc('second',e.occurred_at) THEN w.closed_by_id END
          WHEN e.event_type='PULL_REQUEST_MERGED' THEN CASE WHEN w.merged_at=e.occurred_at THEN w.merged_by_id END
          ELSE t.author_id END
          AND NOT public.person_identity_erased(actor.provider_id,CAST(actor.native_id AS text),'')
        WHERE e.workspace_id=:workspaceId AND e.connection_id=:connectionId
          AND e.event_type IN (:kinds)
        ORDER BY e.occurred_at DESC,e.id DESC LIMIT :maximum
        """)
    List<Event> history(
            long workspaceId, long connectionId, long sourceId, long providerId, Set<String> kinds, int maximum);

    /** @param threadId the id of the tool, which the Mentor reads too, or the id of the row if the tool gave none */
    record Reply(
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
            int line,
            @Nullable Integer startLine,
            @Nullable String originalSha,
            int originalLine,
            @Nullable Integer originalStartLine) {}

    // Limit conversations separately from the activity feed. Each comment needs its own event on this import.
    @NativeQuery("""
        SELECT COALESCE(t.node_id,CAST(t.id AS text)), CASE t.state WHEN 'RESOLVED' THEN true WHEN 'UNRESOLVED' THEN false END, t.outdated,
               c.id, COALESCE(c.created_at,e.occurred_at), c.body, c.html_url,
               a.id,a.login,a.name,a.avatar_url,a.html_url,
               CASE WHEN t.root_comment_id IS NULL THEN c.in_reply_to_id IS NULL ELSE t.root_comment_id=c.id END,
               c.path,c.side,c.start_side,c.commit_id,c.line,c.start_line,c.original_commit_id,c.original_line,c.original_start_line
        FROM activity_event e
        JOIN issue w ON w.id=:sourceId AND w.provider_id=:providerId AND w.repository_id=e.repository_id
        JOIN pull_request_review_comment c ON c.pull_request_id=w.id AND c.provider_id=w.provider_id
            AND c.id=e.target_id AND c.author_id=e.actor_id AND NOT c.authored_text_erased
        JOIN pull_request_review_thread t ON t.id=c.thread_id AND t.pull_request_id=w.id AND t.provider_id=w.provider_id
        JOIN "user" a ON a.id=c.author_id AND a.provider_id=w.provider_id
        WHERE e.workspace_id=:workspaceId AND e.connection_id=:connectionId
          AND e.target_type='review_comment' AND e.event_type='REVIEW_COMMENT_CREATED'
          AND c.body IS NOT NULL AND a.login IS NOT NULL
          AND NOT public.person_identity_erased(a.provider_id,CAST(a.native_id AS text),'')
          AND\s""" + PullRequestReviewCommentRepository.SUBMITTED + """
        ORDER BY COALESCE(c.created_at,e.occurred_at) DESC,c.id DESC LIMIT :maximum
        """)
    List<Reply> replies(long workspaceId, long connectionId, long sourceId, long providerId, int maximum);
}
