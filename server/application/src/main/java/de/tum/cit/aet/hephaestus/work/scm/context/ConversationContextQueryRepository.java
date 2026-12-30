package de.tum.cit.aet.hephaestus.work.scm.context;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.Commit;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitFileChange;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuecomment.IssueComment;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.RequestedReviewer;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewcomment.PullRequestReviewComment;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.spi.ConversationUserCounts;
import de.tum.cit.aet.hephaestus.work.spi.ConversationWorkQuery;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

/**
 * Read-side SCM queries for Hephaestus's context documents. Each query that lists work reads it under one scope: a
 * repository the workspace monitors, on the workspace's connected instance, that no team of the
 * workspace hides from contributions, by the developer's exact provider actors, and not
 * tombstoned. The monitor and the provider predicate keep a same-path project on another
 * instance out.
 *
 * <p>GitLab reads need the grant for the requested feature even for the author's own work.
 * On GitHub an author can still see their own work. Other work needs a repository grant.
 */
@Repository
public interface ConversationContextQueryRepository extends JpaRepository<User, Long> {

    /**
     * HQL: the repository bound as {@code hiddenRepository} is not one a team of this workspace hides from
     * contributions — the rule Activity and the review history apply, so no list here names work whose reviews Hephaestus
     * may not show. Needs {@code :workspaceId}; a query binds the alias with {@code hiddenRepository = ...}.
     */
    String NOT_HIDDEN = """
                  AND NOT EXISTS (
                      SELECT 1 FROM WorkspaceTeamRepositorySettings wtrs
                      WHERE wtrs.id.workspaceId = :workspaceId
                        AND wtrs.hiddenFromContributions = true
                        AND wtrs.repository =\s""";

    String SUBMITTED_COMMENT = """
          AND (:#{#scope.gitLab()} = true OR EXISTS (
              SELECT 1 FROM PullRequestReview linked WHERE linked.id = c.review.id
                AND linked.providerId = c.providerId AND linked.pullRequest.id = c.pullRequest.id
                AND linked.pullRequest.deletedAt IS NULL
                AND linked.state NOT IN ('PENDING','UNKNOWN')))
        """;

    /**
     * One row per workspace, including zero counts for an account with no connected actor.
     * Each bucket counts the complete verified actor set without adding per-identity totals.
     */
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.work.spi.ConversationUserCounts(
            COALESCE((SELECT COUNT(DISTINCT p1)
                FROM PullRequest p1
                JOIN RepositoryToMonitor rtm1 ON rtm1.nameWithOwner = p1.repository.nameWithOwner
                    AND monitor_covers_repository(rtm1.workspaceId, rtm1.connectionId, rtm1.nativeId, rtm1.providerId, p1.repository.nativeId, p1.repository.providerId) = true
                WHERE p1.author.id IN :#{#scope.userIds()}
                  AND p1.deletedAt IS NULL
                  AND rtm1.workspaceId = :workspaceId
                  AND p1.repository.providerId = :#{#scope.providerId()}
          AND (:#{#scope.gitLab()} = false OR p1.repository.id IN :#{#scope.changes()})
        """ + NOT_HIDDEN + "p1.repository)" + """
                  AND p1.state = de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue.State.OPEN), 0L),
            COALESCE((SELECT COUNT(DISTINCT p2)
                FROM PullRequest p2
                JOIN RepositoryToMonitor rtm2 ON rtm2.nameWithOwner = p2.repository.nameWithOwner
                    AND monitor_covers_repository(rtm2.workspaceId, rtm2.connectionId, rtm2.nativeId, rtm2.providerId, p2.repository.nativeId, p2.repository.providerId) = true
                WHERE p2.author.id IN :#{#scope.userIds()}
                  AND p2.deletedAt IS NULL
                  AND rtm2.workspaceId = :workspaceId
                  AND p2.repository.providerId = :#{#scope.providerId()}
          AND (:#{#scope.gitLab()} = false OR p2.repository.id IN :#{#scope.changes()})
        """ + NOT_HIDDEN + "p2.repository)" + """
                  AND p2.mergedAt > :#{#weeks.weekAgo()}
                  AND p2.mergedAt <= :#{#weeks.now()}), 0L),
            COALESCE((SELECT COUNT(DISTINCT p3)
                FROM PullRequest p3
                JOIN RepositoryToMonitor rtm3 ON rtm3.nameWithOwner = p3.repository.nameWithOwner
                    AND monitor_covers_repository(rtm3.workspaceId, rtm3.connectionId, rtm3.nativeId, rtm3.providerId, p3.repository.nativeId, p3.repository.providerId) = true
                WHERE p3.author.id IN :#{#scope.userIds()}
                  AND p3.deletedAt IS NULL
                  AND rtm3.workspaceId = :workspaceId
                  AND p3.repository.providerId = :#{#scope.providerId()}
          AND (:#{#scope.gitLab()} = false OR p3.repository.id IN :#{#scope.changes()})
        """ + NOT_HIDDEN
            + "p3.repository)" + """
                  AND p3.mergedAt > :#{#weeks.twoWeeksAgo()}
                  AND p3.mergedAt <= :#{#weeks.weekAgo()}), 0L),
            COALESCE((SELECT COUNT(DISTINCT i)
                FROM Issue i
                JOIN RepositoryToMonitor rtmi ON rtmi.nameWithOwner = i.repository.nameWithOwner
                    AND monitor_covers_repository(rtmi.workspaceId, rtmi.connectionId, rtmi.nativeId, rtmi.providerId, i.repository.nativeId, i.repository.providerId) = true
                WHERE TYPE(i) = Issue
                  AND i.author.id IN :#{#scope.userIds()}
                  AND i.deletedAt IS NULL
                  AND rtmi.workspaceId = :workspaceId
                  AND i.repository.providerId = :#{#scope.providerId()}
          AND (:#{#scope.gitLab()} = false OR i.repository.id IN :#{#scope.issues()})
        """ + NOT_HIDDEN + "i.repository)" + """
                  AND i.state = de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue.State.OPEN), 0L),
            COALESCE((SELECT COUNT(DISTINCT r1)
                FROM PullRequestReview r1
                JOIN RepositoryToMonitor rtmr1 ON rtmr1.nameWithOwner = r1.pullRequest.repository.nameWithOwner
                    AND monitor_covers_repository(rtmr1.workspaceId, rtmr1.connectionId, rtmr1.nativeId, rtmr1.providerId, r1.pullRequest.repository.nativeId, r1.pullRequest.repository.providerId) = true
                WHERE r1.author.id IN :#{#scope.userIds()}
                  AND r1.pullRequest.deletedAt IS NULL
                  AND rtmr1.workspaceId = :workspaceId
                  AND r1.pullRequest.repository.providerId = :#{#scope.providerId()}
                  AND r1.pullRequest.repository.id IN :#{#scope.changes()}
        """ + NOT_HIDDEN + "r1.pullRequest.repository)"
            + """
                  AND r1.submittedAt > :#{#weeks.weekAgo()}
                  AND r1.submittedAt <= :#{#weeks.now()}), 0L),
            COALESCE((SELECT COUNT(DISTINCT r2)
                FROM PullRequestReview r2
                JOIN RepositoryToMonitor rtmr2 ON rtmr2.nameWithOwner = r2.pullRequest.repository.nameWithOwner
                    AND monitor_covers_repository(rtmr2.workspaceId, rtmr2.connectionId, rtmr2.nativeId, rtmr2.providerId, r2.pullRequest.repository.nativeId, r2.pullRequest.repository.providerId) = true
                WHERE r2.author.id IN :#{#scope.userIds()}
                  AND r2.pullRequest.deletedAt IS NULL
                  AND rtmr2.workspaceId = :workspaceId
                  AND r2.pullRequest.repository.providerId = :#{#scope.providerId()}
                  AND r2.pullRequest.repository.id IN :#{#scope.changes()}
        """ + NOT_HIDDEN + "r2.pullRequest.repository)" + """
                  AND r2.submittedAt > :#{#weeks.twoWeeksAgo()}
                  AND r2.submittedAt <= :#{#weeks.weekAgo()}), 0L),
            COALESCE((SELECT COUNT(DISTINCT r3)
                FROM PullRequestReview r3
                JOIN RepositoryToMonitor rtmr3 ON rtmr3.nameWithOwner = r3.pullRequest.repository.nameWithOwner
                    AND monitor_covers_repository(rtmr3.workspaceId, rtmr3.connectionId, rtmr3.nativeId, rtmr3.providerId, r3.pullRequest.repository.nativeId, r3.pullRequest.repository.providerId) = true
                WHERE r3.pullRequest.author.id IN :#{#scope.userIds()}
                  AND r3.pullRequest.deletedAt IS NULL
                  AND rtmr3.workspaceId = :workspaceId
                  AND r3.pullRequest.repository.providerId = :#{#scope.providerId()}
          AND (:#{#scope.gitLab()} = false OR r3.pullRequest.repository.id IN :#{#scope.changes()})
        """ + NOT_HIDDEN + "r3.pullRequest.repository)" + """
                  AND r3.submittedAt > :#{#weeks.weekAgo()}
                  AND r3.submittedAt <= :#{#weeks.now()}), 0L),
            COALESCE((SELECT COUNT(DISTINCT work)
                FROM PullRequest work
                JOIN RepositoryToMonitor rtmpr ON rtmpr.nameWithOwner = work.repository.nameWithOwner
                    AND monitor_covers_repository(rtmpr.workspaceId, rtmpr.connectionId, rtmpr.nativeId, rtmpr.providerId, work.repository.nativeId, work.repository.providerId) = true
                JOIN work.requestedReviewers request
                WHERE request.user.id IN :#{#scope.userIds()}
                  AND work.deletedAt IS NULL
                  AND work.isDraft = false
                  AND rtmpr.workspaceId = :workspaceId
                  AND work.repository.providerId = :#{#scope.providerId()}
                  AND work.repository.id IN :#{#scope.changes()}
        """
            + NOT_HIDDEN + "work.repository)" + """
                  AND work.state = de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue.State.OPEN
                  AND
        """ + RequestedReviewer.AWAITING_REVIEW + """
                ), 0L),
            COALESCE((SELECT COUNT(DISTINCT t)
                FROM PullRequestReviewThread t
                JOIN RepositoryToMonitor rtmt ON rtmt.nameWithOwner = t.pullRequest.repository.nameWithOwner
                    AND monitor_covers_repository(rtmt.workspaceId, rtmt.connectionId, rtmt.nativeId, rtmt.providerId, t.pullRequest.repository.nativeId, t.pullRequest.repository.providerId) = true
                WHERE t.pullRequest.author.id IN :#{#scope.userIds()}
                  AND t.pullRequest.deletedAt IS NULL
                  AND rtmt.workspaceId = :workspaceId
                  AND t.pullRequest.repository.providerId = :#{#scope.providerId()}
          AND (:#{#scope.gitLab()} = false OR t.pullRequest.repository.id IN :#{#scope.changes()})
        """ + NOT_HIDDEN
            + "t.pullRequest.repository)" + """
                  AND t.pullRequest.state = de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue.State.OPEN
                  AND t.comments IS NOT EMPTY
                  AND t.state = de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewthread.PullRequestReviewThread.State.UNRESOLVED), 0L)
        )
        """)
    ConversationUserCounts fetchUserCounts(
            @Param("workspaceId") Long workspaceId,
            @Param("scope") ScmConversationWorkQuery.Actors scope,
            @Param("gitLab") boolean gitLab,
            @Param("weeks") Weeks weeks);

    /** The bounds of the last week and the one before it. */
    record Weeks(Instant twoWeeksAgo, Instant weekAgo, Instant now) {}

    /**
     * Open issues assigned to the user, most recent first, with their repository, milestone and labels.
     *
     * <p>{@code TYPE(i) = Issue} excludes the {@code PullRequest} subclass rows that share this table
     * under single-table inheritance — without it a GitLab workspace lists merge requests as "assigned
     * open issues", and this list disagrees with the typed open-issue count in
     * {@link #fetchUserCounts}, which already carries the discriminator.
     */
    @Query("""
        SELECT DISTINCT i
        FROM Issue i
        JOIN RepositoryToMonitor rtm ON rtm.nameWithOwner = i.repository.nameWithOwner
            AND monitor_covers_repository(rtm.workspaceId, rtm.connectionId, rtm.nativeId, rtm.providerId, i.repository.nativeId, i.repository.providerId) = true
        LEFT JOIN FETCH i.repository
        LEFT JOIN FETCH i.milestone
        LEFT JOIN FETCH i.labels
        WHERE TYPE(i) = Issue
          AND EXISTS (SELECT assignee.id FROM User assignee
              WHERE assignee.id IN :#{#scope.userIds()} AND assignee MEMBER OF i.assignees)
          AND i.deletedAt IS NULL
          AND rtm.workspaceId = :workspaceId
          AND i.repository.providerId = :#{#scope.providerId()}
          AND (i.repository.id IN :#{#scope.issues()} OR (:#{#scope.gitLab()} = false AND i.author.id IN :#{#scope.userIds()}))
        """ + NOT_HIDDEN + "i.repository)" + """
          AND i.state = de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue.State.OPEN
        ORDER BY i.createdAt DESC, i.id DESC
        """)
    List<Issue> findAssignedOpenIssues(
            @Param("workspaceId") Long workspaceId, @Param("scope") ScmConversationWorkQuery.Actors scope);

    /**
     * Open, ready PRs that ask the user directly for a review they still owe ({@link RequestedReviewer#AWAITING_REVIEW}),
     * including those Activity shows as covered by other reviewers; a request to one of the user's teams is not one.
     */
    @Query("""
        SELECT DISTINCT new de.tum.cit.aet.hephaestus.work.spi.ConversationWorkQuery$RequestedReview(
            work.id,work.number,work.title,work.htmlUrl,author.login,repository.nameWithOwner,work.createdAt)
        FROM PullRequest work
        JOIN RepositoryToMonitor rtm ON rtm.nameWithOwner = work.repository.nameWithOwner
            AND monitor_covers_repository(rtm.workspaceId, rtm.connectionId, rtm.nativeId, rtm.providerId, work.repository.nativeId, work.repository.providerId) = true
        JOIN work.requestedReviewers request
        LEFT JOIN work.author author
        LEFT JOIN work.repository repository
        WHERE request.user.id IN :#{#scope.userIds()}
          AND work.deletedAt IS NULL
          AND work.isDraft = false
          AND rtm.workspaceId = :workspaceId
          AND work.repository.providerId = :#{#scope.providerId()}
          AND work.repository.id IN :#{#scope.changes()}
        """ + NOT_HIDDEN + "work.repository)" + """
          AND work.state = de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue.State.OPEN
          AND
        """ + RequestedReviewer.AWAITING_REVIEW + """
        ORDER BY work.createdAt DESC
        """)
    List<ConversationWorkQuery.RequestedReview> findPendingReviewRequestPrs(
            @Param("workspaceId") Long workspaceId,
            @Param("scope") ScmConversationWorkQuery.Actors scope,
            @Param("gitLab") boolean gitLab);

    /**
     * The developer's own authored pull requests, most recently active first — the work itself, so Hephaestus has a
     * concrete, linkable inventory of what they shipped. {@code FROM PullRequest} narrows to the pull-request
     * discriminator (single-table inheritance), so issues never leak in.
     */
    @Query("""
        SELECT p
        FROM PullRequest p
        WHERE p.author.id IN :#{#scope.userIds()}
          AND p.deletedAt IS NULL
          AND EXISTS (SELECT 1 FROM RepositoryToMonitor rtm WHERE rtm.workspaceId = :workspaceId
              AND rtm.nameWithOwner = p.repository.nameWithOwner
              AND monitor_covers_repository(rtm.workspaceId, rtm.connectionId, rtm.nativeId, rtm.providerId, p.repository.nativeId, p.repository.providerId) = true)
          AND p.repository.providerId = :#{#scope.providerId()}
          AND (:#{#scope.gitLab()} = false OR p.repository.id IN :#{#scope.changes()})
        """ + NOT_HIDDEN + "p.repository)" + """
        ORDER BY COALESCE(p.updatedAt, p.createdAt) DESC NULLS LAST, p.id DESC
        """)
    List<PullRequest> findRecentAuthoredPullRequests(
            @Param("workspaceId") Long workspaceId,
            @Param("scope") ScmConversationWorkQuery.Actors scope,
            Pageable page);

    /**
     * The developer's own authored issues (excluding pull requests via {@code TYPE(i) = Issue}), most recently active
     * first. Companion to {@link #findRecentAuthoredPullRequests}.
     */
    @Query("""
        SELECT i
        FROM Issue i
        WHERE i.author.id IN :#{#scope.userIds()}
          AND i.deletedAt IS NULL
          AND EXISTS (SELECT 1 FROM RepositoryToMonitor rtm WHERE rtm.workspaceId = :workspaceId
              AND rtm.nameWithOwner = i.repository.nameWithOwner
              AND monitor_covers_repository(rtm.workspaceId, rtm.connectionId, rtm.nativeId, rtm.providerId, i.repository.nativeId, i.repository.providerId) = true)
          AND i.repository.providerId = :#{#scope.providerId()}
          AND (:#{#scope.gitLab()} = false OR i.repository.id IN :#{#scope.issues()})
          AND TYPE(i) = Issue
        """ + NOT_HIDDEN + "i.repository)" + """
        ORDER BY COALESCE(i.updatedAt, i.createdAt) DESC NULLS LAST, i.id DESC
        """)
    List<Issue> findRecentAuthoredIssues(
            @Param("workspaceId") Long workspaceId,
            @Param("scope") ScmConversationWorkQuery.Actors scope,
            Pageable page);

    /** The developer's open authored pull requests in scope, most recently updated first. */
    @Query("""
        SELECT p
        FROM PullRequest p
        JOIN p.repository r
        WHERE p.author.id IN :#{#scope.userIds()}
          AND p.deletedAt IS NULL
          AND p.state = de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue.State.OPEN
          AND EXISTS (SELECT 1 FROM RepositoryToMonitor rtm WHERE rtm.workspaceId = :workspaceId
              AND rtm.nameWithOwner = r.nameWithOwner
              AND monitor_covers_repository(rtm.workspaceId, rtm.connectionId, rtm.nativeId, rtm.providerId, r.nativeId, r.providerId) = true)
          AND r.providerId = :#{#scope.providerId()}
          AND (:#{#scope.gitLab()} = false OR r.id IN :#{#scope.codeChanges()})
        """ + NOT_HIDDEN + "r)" + """
        ORDER BY p.updatedAt DESC NULLS LAST, p.id DESC
        """)
    List<PullRequest> findOpenAuthoredPullRequestsOnInstance(
            @Param("workspaceId") Long workspaceId,
            @Param("scope") ScmConversationWorkQuery.Actors scope,
            Pageable page);

    /**
     * One pull request the developer authored, in whatever state is stored — open, closed or merged — under the
     * scope of {@link #findOpenAuthoredPullRequestsOnInstance} otherwise.
     */
    @Query("""
        SELECT p
        FROM PullRequest p
        JOIN p.repository r
        WHERE p.id = :pullRequestId
          AND p.author.id IN :#{#scope.userIds()}
          AND p.deletedAt IS NULL
          AND EXISTS (SELECT 1 FROM RepositoryToMonitor rtm WHERE rtm.workspaceId = :workspaceId
              AND rtm.nameWithOwner = r.nameWithOwner
              AND monitor_covers_repository(rtm.workspaceId, rtm.connectionId, rtm.nativeId, rtm.providerId, r.nativeId, r.providerId) = true)
          AND r.providerId = :#{#scope.providerId()}
          AND (:#{#scope.gitLab()} = false OR r.id IN :#{#scope.codeChanges()})
        """ + NOT_HIDDEN + "r)")
    List<PullRequest> findAuthoredPullRequestOnInstance(
            @Param("workspaceId") Long workspaceId,
            @Param("scope") ScmConversationWorkQuery.Actors scope,
            @Param("pullRequestId") Long pullRequestId);

    /**
     * The issues the provider records {@code pullRequestId} as closing — GitHub's closing references, GitLab's
     * closes-issues — under the same scope as {@link #findAuthoredPullRequestOnInstance}. Only issues of the pull
     * request's own repository that are not tombstoned, lowest number first; a caller passes its cap plus one to
     * learn whether more exist. An issue of someone else needs a confirmed repository.
     */
    @Query("""
        SELECT DISTINCT i
        FROM PullRequest p
        JOIN p.repository r
        JOIN RepositoryToMonitor rtm ON rtm.nameWithOwner = r.nameWithOwner
            AND monitor_covers_repository(rtm.workspaceId, rtm.connectionId, rtm.nativeId, rtm.providerId, r.nativeId, r.providerId) = true
        JOIN p.closingIssues i
        WHERE p.id = :pullRequestId
          AND p.author.id IN :#{#scope.userIds()}
          AND p.deletedAt IS NULL
          AND rtm.workspaceId = :workspaceId
          AND r.providerId = :#{#scope.providerId()}
          AND (r.id IN :#{#scope.issues()} OR (:#{#scope.gitLab()} = false AND i.author.id IN :#{#scope.userIds()}))
        """ + NOT_HIDDEN + "r)" + """
          AND TYPE(i) = Issue
          AND i.repository = p.repository
          AND i.deletedAt IS NULL
        ORDER BY i.number ASC, i.id ASC
        """)
    List<Issue> findClosingIssuesOfAuthoredPullRequest(
            @Param("workspaceId") Long workspaceId,
            @Param("scope") ScmConversationWorkQuery.Actors scope,
            @Param("pullRequestId") Long pullRequestId,
            Pageable page);

    /** A pull request's inline comments, a thread at a time: unresolved threads first, each thread oldest first. */
    @Query("""
        SELECT c
        FROM PullRequestReviewComment c
        JOIN FETCH c.thread t
        LEFT JOIN FETCH t.resolvedBy
        LEFT JOIN FETCH c.author
        WHERE c.pullRequest.id = :pullRequestId
          AND c.pullRequest.deletedAt IS NULL
        """ + SUBMITTED_COMMENT + """
        ORDER BY CASE WHEN t.state = de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewthread.PullRequestReviewThread.State.UNRESOLVED THEN 0 ELSE 1 END,
                 t.id DESC, c.createdAt ASC, c.id ASC
        """)
    @WorkspaceAgnostic("Reads one pull request that MergeReadinessContentSource first resolved through the"
            + " workspace's monitored repository scope")
    List<PullRequestReviewComment> findThreadCommentsUnresolvedFirst(
            @Param("pullRequestId") Long pullRequestId,
            @Param("scope") ScmConversationWorkQuery.Actors scope,
            Pageable page);

    /** Which requests still await a verdict under the GitLab rule, including its standing reviews. */
    @WorkspaceAgnostic("Reads one pull request that MergeReadinessContentSource first resolved through the"
            + " workspace's monitors (findAuthoredPullRequestOnInstance, findOpenAuthoredPullRequestsOnInstance)")
    @Query("""
        SELECT request.user.id
        FROM PullRequest work
        JOIN work.requestedReviewers request
        WHERE work.id = :pullRequestId
          AND work.deletedAt IS NULL
          AND
        """ + RequestedReviewer.AWAITING_GITLAB_REVIEW)
    Set<Long> findAwaitingReviewerIds(@Param("pullRequestId") Long pullRequestId);

    /** The commits the provider associates with a pull request, oldest first. */
    @WorkspaceAgnostic("Reads one pull request that MergeReadinessContentSource first resolved through the"
            + " workspace's monitors (findAuthoredPullRequestOnInstance, findOpenAuthoredPullRequestsOnInstance)")
    @Query("""
        SELECT c
        FROM Commit c
        JOIN c.associatedPullRequests p
        WHERE p.id = :pullRequestId
          AND p.deletedAt IS NULL
        ORDER BY c.authoredAt ASC, c.id ASC
        """)
    List<Commit> findCommitsOfPullRequest(@Param("pullRequestId") Long pullRequestId, Pageable page);

    /** How many of a pull request's stored commits there are, and how many have their file changes captured. */
    @WorkspaceAgnostic("Reads one pull request that MergeReadinessContentSource first resolved through the"
            + " workspace's monitors (findAuthoredPullRequestOnInstance, findOpenAuthoredPullRequestsOnInstance)")
    @Query("""
        SELECT COUNT(c) AS stored, COUNT(c.gitDetailsCapturedAt) AS captured
        FROM Commit c
        JOIN c.associatedPullRequests p
        WHERE p.id = :pullRequestId
          AND p.deletedAt IS NULL
        """)
    CommitCoverage countCommitsOfPullRequest(@Param("pullRequestId") Long pullRequestId);

    interface CommitCoverage {
        long getStored();

        long getCaptured();
    }

    /** The file changes of a pull request's captured commits, a commit at a time. */
    @WorkspaceAgnostic("Reads one pull request that MergeReadinessContentSource first resolved through the"
            + " workspace's monitors (findAuthoredPullRequestOnInstance, findOpenAuthoredPullRequestsOnInstance)")
    @Query("""
        SELECT f
        FROM CommitFileChange f
        JOIN f.commit c
        JOIN c.associatedPullRequests p
        WHERE p.id = :pullRequestId
          AND p.deletedAt IS NULL
        ORDER BY c.authoredAt ASC, c.id ASC, f.id ASC
        """)
    List<CommitFileChange> findFileChangesOfPullRequest(@Param("pullRequestId") Long pullRequestId, Pageable page);

    /**
     * One issue the developer authored or is assigned to, in any stored state, under the scope of
     * {@link #findAuthoredPullRequestOnInstance}.
     */
    @Query("""
        SELECT DISTINCT i
        FROM Issue i
        JOIN i.repository r
        JOIN RepositoryToMonitor rtm ON rtm.nameWithOwner = r.nameWithOwner
            AND monitor_covers_repository(rtm.workspaceId, rtm.connectionId, rtm.nativeId, rtm.providerId, r.nativeId, r.providerId) = true
        LEFT JOIN i.assignees assignee
        WHERE TYPE(i) = Issue
          AND i.id = :issueId
          AND i.deletedAt IS NULL
          AND rtm.workspaceId = :workspaceId
          AND r.providerId = :#{#scope.providerId()}
          AND (i.author.id IN :#{#scope.userIds()} OR assignee.id IN :#{#scope.userIds()})
          AND (r.id IN :#{#scope.issues()} OR (:#{#scope.gitLab()} = false AND i.author.id IN :#{#scope.userIds()}))
        """ + NOT_HIDDEN + "r)")
    List<Issue> findOwnIssueOnInstance(
            @Param("workspaceId") Long workspaceId,
            @Param("scope") ScmConversationWorkQuery.Actors scope,
            @Param("issueId") Long issueId);

    /**
     * The pull requests the provider records as closing {@code issueId}, newest first, each under the scope its issue
     * was read with: monitored by the workspace, on its connected instance, not tombstoned and not hidden.
     */
    @Query("""
        SELECT p
        FROM PullRequest p
        JOIN p.closingIssues i
        LEFT JOIN FETCH p.author
        WHERE i.id = :issueId
          AND p.deletedAt IS NULL
          AND EXISTS (SELECT 1 FROM RepositoryToMonitor rtm WHERE rtm.workspaceId = :workspaceId
              AND rtm.nameWithOwner = p.repository.nameWithOwner
              AND monitor_covers_repository(rtm.workspaceId, rtm.connectionId, rtm.nativeId, rtm.providerId, p.repository.nativeId, p.repository.providerId) = true)
          AND p.repository.providerId = :#{#scope.providerId()}
          AND (p.repository.id IN :#{#scope.changes()} OR (:#{#scope.gitLab()} = false AND p.author.id IN :#{#scope.userIds()}))
        """ + NOT_HIDDEN + "p.repository)" + """
        ORDER BY p.createdAt DESC, p.id DESC
        """)
    List<PullRequest> findPullRequestsClosingIssue(
            @Param("workspaceId") Long workspaceId,
            @Param("scope") ScmConversationWorkQuery.Actors scope,
            @Param("issueId") Long issueId,
            Pageable page);

    /**
     * The related issues an issue names, each under the scope the issue was read with. Related work can sit in another
     * repository, so each relation is read with the predicates of its own, never loaded and then filtered.
     */
    String RELATED_IN_SCOPE = """
          AND r.deletedAt IS NULL
          AND rtm.workspaceId = :workspaceId
          AND repo.providerId = :#{#scope.providerId()}
          AND (repo.id IN :#{#scope.issues()} OR (:#{#scope.gitLab()} = false AND r.author.id IN :#{#scope.userIds()}))
        """ + NOT_HIDDEN + "repo)" + """
        ORDER BY r.number ASC, r.id ASC
        """;

    /** Joins the monitor of a related issue's repository {@code repo}. */
    String RELATED_MONITOR = """
        JOIN RepositoryToMonitor rtm ON rtm.nameWithOwner = repo.nameWithOwner
            AND monitor_covers_repository(rtm.workspaceId, rtm.connectionId, rtm.nativeId, rtm.providerId, repo.nativeId, repo.providerId) = true
        """;

    /** The issue's parent, when it is in scope. */
    @Query("""
        SELECT DISTINCT r
        FROM Issue i
        JOIN i.parentIssue r
        JOIN r.repository repo
        """ + RELATED_MONITOR + """
        WHERE i.id = :issueId
          AND TYPE(i) = Issue
          AND i.deletedAt IS NULL
          AND TYPE(r) = Issue
        """ + RELATED_IN_SCOPE)
    List<Issue> findParentInScope(
            @Param("workspaceId") Long workspaceId,
            @Param("scope") ScmConversationWorkQuery.Actors scope,
            @Param("issueId") Long issueId,
            Pageable page);

    /** The issue's sub-issues in scope. */
    @Query("""
        SELECT DISTINCT r
        FROM Issue r
        JOIN r.repository repo
        """ + RELATED_MONITOR + """
        WHERE r.parentIssue.id = :issueId
          AND TYPE(r) = Issue
        """ + RELATED_IN_SCOPE)
    List<Issue> findSubIssuesInScope(
            @Param("workspaceId") Long workspaceId,
            @Param("scope") ScmConversationWorkQuery.Actors scope,
            @Param("issueId") Long issueId,
            Pageable page);

    /** The issues in scope that block the issue. */
    @Query("""
        SELECT DISTINCT r
        FROM Issue i
        JOIN i.blockedBy r
        JOIN r.repository repo
        """ + RELATED_MONITOR + """
        WHERE i.id = :issueId
          AND TYPE(i) = Issue
          AND i.deletedAt IS NULL
          AND TYPE(r) = Issue
        """ + RELATED_IN_SCOPE)
    List<Issue> findBlockersInScope(
            @Param("workspaceId") Long workspaceId,
            @Param("scope") ScmConversationWorkQuery.Actors scope,
            @Param("issueId") Long issueId,
            Pageable page);

    /** The issues in scope that the issue blocks. */
    @Query("""
        SELECT DISTINCT r
        FROM Issue i
        JOIN i.blocking r
        JOIN r.repository repo
        """ + RELATED_MONITOR + """
        WHERE i.id = :issueId
          AND TYPE(i) = Issue
          AND i.deletedAt IS NULL
          AND TYPE(r) = Issue
        """ + RELATED_IN_SCOPE)
    List<Issue> findBlockedInScope(
            @Param("workspaceId") Long workspaceId,
            @Param("scope") ScmConversationWorkQuery.Actors scope,
            @Param("issueId") Long issueId,
            Pageable page);

    // Activity: the developer's own dated actions, in monitored repositories no team hides

    /** Pull requests the developer authored that opened, merged or closed since {@code since}, latest first. */
    @Query("""
        SELECT p
        FROM PullRequest p
        LEFT JOIN FETCH p.repository
        WHERE p.author.id IN :#{#scope.userIds()}
          AND p.deletedAt IS NULL
          AND EXISTS (SELECT 1 FROM RepositoryToMonitor rtm WHERE rtm.workspaceId = :workspaceId
              AND rtm.nameWithOwner = p.repository.nameWithOwner
              AND monitor_covers_repository(rtm.workspaceId, rtm.connectionId, rtm.nativeId, rtm.providerId, p.repository.nativeId, p.repository.providerId) = true)
          AND p.repository.providerId = :#{#scope.providerId()}
          AND (:#{#scope.gitLab()} = false OR p.repository.id IN :#{#scope.changes()})
          AND (p.createdAt >= :since OR p.mergedAt >= :since OR p.closedAt >= :since)
        """ + NOT_HIDDEN + "p.repository)" + """
        ORDER BY COALESCE(p.mergedAt, p.closedAt, p.createdAt) DESC, p.id DESC
        """)
    List<PullRequest> findAuthoredPullRequestsActiveSince(
            @Param("workspaceId") Long workspaceId,
            @Param("scope") ScmConversationWorkQuery.Actors scope,
            @Param("since") Instant since,
            Pageable page);

    /** Issues the developer authored that opened or closed since {@code since}, latest first. */
    @Query("""
        SELECT i
        FROM Issue i
        LEFT JOIN FETCH i.repository
        WHERE TYPE(i) = Issue
          AND i.author.id IN :#{#scope.userIds()}
          AND i.deletedAt IS NULL
          AND EXISTS (SELECT 1 FROM RepositoryToMonitor rtm WHERE rtm.workspaceId = :workspaceId
              AND rtm.nameWithOwner = i.repository.nameWithOwner
              AND monitor_covers_repository(rtm.workspaceId, rtm.connectionId, rtm.nativeId, rtm.providerId, i.repository.nativeId, i.repository.providerId) = true)
          AND i.repository.providerId = :#{#scope.providerId()}
          AND (:#{#scope.gitLab()} = false OR i.repository.id IN :#{#scope.issues()})
          AND (i.createdAt >= :since OR i.closedAt >= :since)
        """ + NOT_HIDDEN + "i.repository)" + """
        ORDER BY COALESCE(i.closedAt, i.createdAt) DESC, i.id DESC
        """)
    List<Issue> findAuthoredIssuesActiveSince(
            @Param("workspaceId") Long workspaceId,
            @Param("scope") ScmConversationWorkQuery.Actors scope,
            @Param("since") Instant since,
            Pageable page);

    /** Reviews the developer gave on other people's pull requests since {@code since}, newest first. */
    @Query("""
        SELECT r
        FROM PullRequestReview r
        JOIN FETCH r.pullRequest pr
        LEFT JOIN FETCH pr.author
        LEFT JOIN FETCH pr.repository
        WHERE r.author.id IN :#{#scope.userIds()}
          AND r.pullRequest.deletedAt IS NULL
          AND (pr.author IS NULL OR pr.author.id NOT IN :#{#scope.userIds()})
          AND r.submittedAt >= :since
          AND EXISTS (SELECT 1 FROM RepositoryToMonitor rtm WHERE rtm.workspaceId = :workspaceId
              AND rtm.nameWithOwner = pr.repository.nameWithOwner
              AND monitor_covers_repository(rtm.workspaceId, rtm.connectionId, rtm.nativeId, rtm.providerId, pr.repository.nativeId, pr.repository.providerId) = true)
          AND pr.repository.providerId = :#{#scope.providerId()}
          AND pr.repository.id IN :#{#scope.changes()}
        """ + NOT_HIDDEN + "pr.repository)" + """
        ORDER BY r.submittedAt DESC, r.id DESC
        """)
    List<PullRequestReview> findReviewsGivenSince(
            @Param("workspaceId") Long workspaceId,
            @Param("scope") ScmConversationWorkQuery.Actors scope,
            @Param("since") Instant since,
            Pageable page);

    /** Comments the developer wrote on pull requests and issues since {@code since}, newest first. */
    @Query("""
        SELECT c
        FROM IssueComment c
        JOIN FETCH c.issue i
        LEFT JOIN FETCH i.repository
        WHERE c.author.id IN :#{#scope.userIds()}
          AND c.issue.deletedAt IS NULL
          AND c.createdAt >= :since
          AND EXISTS (SELECT 1 FROM RepositoryToMonitor rtm WHERE rtm.workspaceId = :workspaceId
              AND rtm.nameWithOwner = i.repository.nameWithOwner
              AND monitor_covers_repository(rtm.workspaceId, rtm.connectionId, rtm.nativeId, rtm.providerId, i.repository.nativeId, i.repository.providerId) = true)
          AND i.repository.providerId = :#{#scope.providerId()}
          AND ((type(i) = Issue AND i.repository.id IN :#{#scope.issues()})
            OR (type(i) = PullRequest AND i.repository.id IN :#{#scope.changes()})
            OR (:#{#scope.gitLab()} = false AND i.author.id IN :#{#scope.userIds()}))
        """ + NOT_HIDDEN + "i.repository)" + """
        ORDER BY c.createdAt DESC, c.id DESC
        """)
    List<IssueComment> findCommentsWrittenSince(
            @Param("workspaceId") Long workspaceId,
            @Param("scope") ScmConversationWorkQuery.Actors scope,
            @Param("since") Instant since,
            Pageable page);

    /** Inline review comments the developer wrote since {@code since}, newest first. */
    @Query("""
        SELECT c
        FROM PullRequestReviewComment c
        JOIN FETCH c.pullRequest pr
        LEFT JOIN FETCH pr.repository
        WHERE c.author.id IN :#{#scope.userIds()}
          AND c.pullRequest.deletedAt IS NULL
          AND c.createdAt >= :since
          AND EXISTS (SELECT 1 FROM RepositoryToMonitor rtm WHERE rtm.workspaceId = :workspaceId
              AND rtm.nameWithOwner = pr.repository.nameWithOwner
              AND monitor_covers_repository(rtm.workspaceId, rtm.connectionId, rtm.nativeId, rtm.providerId, pr.repository.nativeId, pr.repository.providerId) = true)
          AND pr.repository.providerId = :#{#scope.providerId()}
          AND (pr.repository.id IN :#{#scope.codeChanges()} OR (:#{#scope.gitLab()} = false AND pr.author.id IN :#{#scope.userIds()}))
        """ + SUBMITTED_COMMENT + """
        """ + NOT_HIDDEN + "pr.repository)" + """
        ORDER BY c.createdAt DESC, c.id DESC
        """)
    List<PullRequestReviewComment> findInlineCommentsWrittenSince(
            @Param("workspaceId") Long workspaceId,
            @Param("scope") ScmConversationWorkQuery.Actors scope,
            @Param("since") Instant since,
            Pageable page);

    /** Commits the developer authored since {@code since}, newest first. */
    @Query("""
        SELECT c
        FROM Commit c
        JOIN FETCH c.repository repo
        WHERE c.author.id IN :#{#scope.userIds()}
          AND c.authoredAt >= :since
          AND EXISTS (SELECT 1 FROM RepositoryToMonitor rtm WHERE rtm.workspaceId = :workspaceId
              AND rtm.nameWithOwner = repo.nameWithOwner
              AND monitor_covers_repository(rtm.workspaceId, rtm.connectionId, rtm.nativeId, rtm.providerId, repo.nativeId, repo.providerId) = true)
          AND repo.providerId = :#{#scope.providerId()}
          AND (:#{#scope.gitLab()} = false OR repo.id IN :#{#scope.files()})
        """ + NOT_HIDDEN + "repo)" + """
        ORDER BY c.authoredAt DESC, c.id DESC
        """)
    List<Commit> findCommitsAuthoredSince(
            @Param("workspaceId") Long workspaceId,
            @Param("scope") ScmConversationWorkQuery.Actors scope,
            @Param("since") Instant since,
            Pageable page);
}
