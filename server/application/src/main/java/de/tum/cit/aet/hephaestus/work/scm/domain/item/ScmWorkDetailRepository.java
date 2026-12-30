package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.work.activity.overview.WorkItemQueryRepository;
import de.tum.cit.aet.hephaestus.work.item.Item;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.CheckState;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.HeadCheckRuns;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.HeadPipelineDetails;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.ReviewDecision;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReview;
import java.time.Instant;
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
        SELECT new de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmWorkDetailRepository$Work(
          r.id,r.providerId,r.nameWithOwner,r.htmlUrl,w.state,w.body,w.createdAt,w.updatedAt,
          p.isDraft,p.reviewDecision,p.headRefName,p.baseRefName,p.headRefOid,p.baseRefOid,p.headCheckSha,p.headCheckState,
          p.headCheckRuns,p.headPipelineDetails,p.headCheckObservedAt,
          CASE WHEN p.readWholeAt IS NOT NULL OR p.commits>0 THEN p.changedFiles END,
          CASE WHEN p.readWholeAt IS NOT NULL OR p.commits>0 THEN p.additions END,
          CASE WHEN p.readWholeAt IS NOT NULL OR p.commits>0 THEN p.deletions END,a.id,a.login,a.name,a.avatarUrl,a.htmlUrl)
        FROM Item i JOIN Issue w ON w.id=i.sourceId JOIN w.repository r
        LEFT JOIN PullRequest p ON p.id=w.id
        LEFT JOIN w.author a ON a.providerId=r.providerId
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
        AND (p.author IS NULL OR a<>p.author) AND a.type=de.tum.cit.aet.hephaestus.work.scm.domain.user.User$Type.USER
        AND FUNCTION('person_identity_erased', a.providerId, CAST(a.nativeId AS String), '') = FALSE
        AND
        """ + PullRequestReview.STANDING)
    List<WorkItemQueryRepository.StandingReview> reviews(
            long workspaceId, List<Long> itemIds, List<Long> connectionIds);

    @Query("""
        SELECT p.id AS pullRequestId, a AS reviewer, request.reviewState AS reviewState
        FROM Item i JOIN PullRequest p ON p.id=i.sourceId JOIN RequestedReviewer request ON request.pullRequest=p JOIN request.user a
        WHERE i.workspaceId=:workspaceId AND i.id IN :itemIds AND i.connectionId IN :connectionIds AND i.removedAt IS NULL
        AND a.providerId=p.providerId AND (p.author IS NULL OR a<>p.author) AND a.type=de.tum.cit.aet.hephaestus.work.scm.domain.user.User$Type.USER
        AND FUNCTION('person_identity_erased', a.providerId, CAST(a.nativeId AS String), '') = FALSE
        """)
    List<WorkItemQueryRepository.ReviewRequest> requests(
            long workspaceId, List<Long> itemIds, List<Long> connectionIds);

    record Tag(long itemId, long id, String name, String color) {}

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmWorkDetailRepository$Tag(i.id,l.id,l.name,l.color)
        FROM Item i JOIN Issue w ON w.id=i.sourceId JOIN w.labels l
        WHERE i.workspaceId=:workspaceId AND i.id IN :itemIds AND i.connectionId IN :connectionIds AND i.removedAt IS NULL
          AND l.repository.id=w.repository.id AND l.providerId=w.providerId AND l.name IS NOT NULL AND l.color IS NOT NULL
        ORDER BY l.name,l.id
        """)
    List<Tag> labels(long workspaceId, List<Long> itemIds, List<Long> connectionIds);

    record Event(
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
          SELECT c.id,'review_comment',c.author_id,c.body,c.path,CASE WHEN c.line>0 THEN c.line END,CAST(thread.id AS text),NULL,c.html_url FROM pull_request_review_comment c
          LEFT JOIN pull_request_review_thread thread ON thread.id=c.thread_id AND thread.pull_request_id=c.pull_request_id AND thread.provider_id=c.provider_id
          WHERE c.pull_request_id=:sourceId AND c.provider_id=:providerId AND NOT c.authored_text_erased
          UNION ALL
          SELECT r.id,'review',r.author_id,r.body,NULL,NULL,NULL,CASE WHEN NOT r.is_dismissed THEN r.state END,r.html_url FROM pull_request_review r
          WHERE r.pull_request_id=:sourceId AND r.provider_id=:providerId AND NOT r.authored_text_erased
            AND r.state <> 'PENDING'
        )
        SELECT e.event_type,e.occurred_at,actor.id,actor.login,actor.name,actor.avatar_url,actor.html_url,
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
}
