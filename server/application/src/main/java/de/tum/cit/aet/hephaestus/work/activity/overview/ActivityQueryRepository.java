package de.tum.cit.aet.hephaestus.work.activity.overview;

import de.tum.cit.aet.hephaestus.platform.time.TimeRange;
import de.tum.cit.aet.hephaestus.work.activity.ActivityEvent;
import de.tum.cit.aet.hephaestus.work.activity.ActivityEventType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * Lists ledger events grouped by work. The page selects latest timestamps before counting its groups.
 * Time ranges are half-open: {@code [from, to)}.
 */
@org.springframework.stereotype.Repository
public interface ActivityQueryRepository extends Repository<ActivityEvent, UUID> {

    /** What counts: actors in scope, the event types asked for, and never a review of one's own work. */
    String COUNTED = """
            e.workspaceId = :#{#scope.workspaceId()}
            AND e.actorId IN :#{#scope.actorIds()}
            AND e.repositoryId IN :#{#scope.repositoryIds()}
            AND EXISTS (
                SELECT 1 FROM RepositoryToMonitor m, Repository r
                WHERE r.id = e.repositoryId AND EXISTS (SELECT 1 FROM User u WHERE u.id = e.actorId AND u.providerId = r.providerId)
                  AND m.workspaceId = e.workspaceId AND m.connectionId = e.connectionId
                  AND ((m.id IN :#{#scope.issueMonitors()} AND (e.targetType = 'issue'
                          OR (e.targetType = 'issue_comment' AND type(issueTarget) = Issue)))
                    OR (m.id IN :#{#scope.changeMonitors()} AND (e.targetType IN ('pull_request', 'review', 'review_comment')
                          OR (e.targetType = 'issue_comment' AND type(issueTarget) = PullRequest)))
                    OR (m.id IN :#{#scope.issueMonitors()} AND m.id IN :#{#scope.changeMonitors()}))
                  AND (e.targetType <> 'review_comment' OR m.id IN :#{#scope.standaloneCommentMonitors()}
                      OR EXISTS (SELECT 1 FROM PullRequestReview linked WHERE linked.id=codeComment.review.id
                          AND linked.pullRequest.id=codeComment.pullRequest.id AND linked.providerId=codeComment.providerId
                          AND linked.state NOT IN ('PENDING','UNKNOWN')))
                  AND m.nameWithOwner = r.nameWithOwner
                  AND monitor_covers_repository(m.workspaceId, m.connectionId, m.nativeId, m.providerId, r.nativeId, r.providerId) = true
            )
            AND e.eventType IN :eventTypes
            AND e.occurredAt >= :#{#range.from()}
            AND e.occurredAt < :#{#range.to()}
            AND (e.targetType <> 'review' OR reviewedWork.author.id IS NULL
                OR reviewedWork.author.id <> e.actorId)
            """;

    /**
     * A team's activity, as its workspace team settings define it: in repositories the team can access and has
     * not hidden, and reviews only on pull requests carrying one of the team's labels where it filters by label.
     */
    String IN_TEAMS = """
            AND (e.repositoryId IS NULL OR EXISTS (
                SELECT 1 FROM TeamRepositoryPermission trp
                WHERE trp.repository.id = e.repositoryId
                AND trp.team.id IN :#{#scope.teamIds()}
            ))
            AND (e.repositoryId IS NULL OR NOT EXISTS (
                SELECT 1 FROM WorkspaceTeamRepositorySettings wtrs
                WHERE wtrs.repository.id = e.repositoryId
                AND wtrs.id.workspaceId = :#{#scope.workspaceId()}
                AND wtrs.team.id IN :#{#scope.teamIds()}
                AND wtrs.hiddenFromContributions = true
            ))
            AND (e.targetType <> 'review' OR EXISTS (
                SELECT 1 FROM PullRequestReview prr
                WHERE prr.id = e.targetId
                AND (
                    NOT EXISTS (
                        SELECT 1 FROM WorkspaceTeamLabelFilter wtlf
                        WHERE wtlf.id.workspaceId = :#{#scope.workspaceId()}
                        AND wtlf.team.id IN :#{#scope.teamIds()}
                        AND wtlf.label.repository = prr.pullRequest.repository
                    )
                    OR EXISTS (
                        SELECT 1 FROM WorkspaceTeamLabelFilter wtlf
                        JOIN wtlf.label lbl
                        WHERE wtlf.id.workspaceId = :#{#scope.workspaceId()}
                        AND wtlf.team.id IN :#{#scope.teamIds()}
                        AND wtlf.label.repository = prr.pullRequest.repository
                        AND lbl MEMBER OF prr.pullRequest.labels
                    )
                )
            ))
            """;

    /**
     * The pull request or issue an event happened on: its target, or the pull request or issue its review or
     * comment belongs to; null when that is not known.
     */
    String WORK_ID = """
            CASE e.targetType
                WHEN 'pull_request' THEN e.targetId
                WHEN 'issue' THEN e.targetId
                WHEN 'review' THEN review.pullRequest.id
                WHEN 'issue_comment' THEN comment.issue.id
                WHEN 'review_comment' THEN codeComment.pullRequest.id
            END
            """;

    /** Counted events with the group they belong to: their work, or the event alone when its work is not known. */
    String GROUPED = "SELECT CASE WHEN (" + WORK_ID + ") IS NULL THEN concat('event:', cast(e.id AS String))"
            + " ELSE concat('work:', cast((" + WORK_ID + ") AS String)) END AS id,"
            + """
                e.id AS eventId, e.occurredAt AS occurredAt, e.eventType AS eventType, e.actorId AS actorId,
                e.connectionId AS connectionId, e.repositoryId AS repositoryId, e.eventKey AS eventKey,
                CASE
                    WHEN e.targetType='review' AND NOT review.authoredTextErased AND review.author.id=e.actorId
                        AND review.providerId=reviewedWork.providerId AND review.state <> 'PENDING' THEN review.htmlUrl
                    WHEN e.targetType='issue_comment' AND NOT comment.authoredTextErased AND comment.author.id=e.actorId
                        AND comment.providerId=issueTarget.providerId THEN comment.htmlUrl
                    WHEN e.targetType='review_comment' AND NOT codeComment.authoredTextErased AND codeComment.author.id=e.actorId
                        AND codeComment.providerId=codeTarget.providerId THEN codeComment.htmlUrl
                END AS permalink
            FROM ActivityEvent e
            LEFT JOIN PullRequestReview review ON e.targetType = 'review' AND review.id = e.targetId
            LEFT JOIN Issue reviewedWork ON reviewedWork.id = review.pullRequest.id
            LEFT JOIN IssueComment comment ON e.targetType = 'issue_comment' AND comment.id = e.targetId
            LEFT JOIN Issue issueTarget ON issueTarget.id = comment.issue.id
            LEFT JOIN PullRequestReviewComment codeComment
                ON e.targetType = 'review_comment' AND codeComment.id = e.targetId
            LEFT JOIN Issue codeTarget ON codeTarget.id = codeComment.pullRequest.id
            WHERE
            """;

    String EVENT = "de.tum.cit.aet.hephaestus.work.activity.ActivityEventType.";

    /**
     * The groups after the cursor {@code after}, latest activity first, each with how often every kind happened in
     * it and whom it counts for. A column per kind, of that kind's event
     * type in {@link ActivityKind}.
     */
    String WORK_PAGE = "SELECT grouped.id AS id, MAX(grouped.occurredAt) AS lastOccurredAt,"
            + " grouped.connectionId AS connectionId, grouped.repositoryId AS repositoryId,"
            + " COUNT(*) FILTER (WHERE grouped.eventType = " + EVENT + "PULL_REQUEST_OPENED) AS pullRequestsOpened,"
            + " COUNT(*) FILTER (WHERE grouped.eventType = " + EVENT + "PULL_REQUEST_MERGED) AS pullRequestsMerged,"
            + " COUNT(*) FILTER (WHERE grouped.eventType = " + EVENT + "PULL_REQUEST_CLOSED) AS pullRequestsClosed,"
            + " COUNT(*) FILTER (WHERE grouped.eventType = " + EVENT + "REVIEW_APPROVED) AS approvals,"
            + " COUNT(*) FILTER (WHERE grouped.eventType = " + EVENT + "REVIEW_CHANGES_REQUESTED) AS changeRequests,"
            + " COUNT(*) FILTER (WHERE grouped.eventType = " + EVENT + "REVIEW_COMMENTED) AS commentReviews,"
            + " COUNT(*) FILTER (WHERE grouped.eventType = " + EVENT + "COMMENT_CREATED) AS comments,"
            + " COUNT(*) FILTER (WHERE grouped.eventType = " + EVENT + "REVIEW_COMMENT_CREATED) AS codeComments,"
            + " COUNT(*) FILTER (WHERE grouped.eventType = " + EVENT + "ISSUE_CREATED) AS issuesOpened,"
            + " COUNT(*) FILTER (WHERE grouped.eventType = " + EVENT + "ISSUE_CLOSED) AS issuesClosed,"
            + " LISTAGG(DISTINCT cast(grouped.actorId AS String), ',') AS actorIds"
            + " FROM grouped grouped JOIN page page ON page.id = grouped.id ";

    String PAGE_END = """
            GROUP BY grouped.id, grouped.connectionId, grouped.repositoryId
            ORDER BY MAX(grouped.occurredAt) DESC, grouped.id DESC
            """;

    // A mirror can belong to two readable imports. Use the import with the latest matching event
    // for the whole item, including its cursor, people, counts and recent occurrences.
    String CANDIDATES = "WITH candidates AS (" + GROUPED;
    String SELECT_IMPORT = """
            ), preferred AS (
                SELECT c.id AS id, c.eventId AS eventId, c.occurredAt AS occurredAt, c.eventType AS eventType,
                    c.actorId AS actorId, c.permalink AS permalink, c.connectionId AS connectionId, c.repositoryId AS repositoryId,
                    first_value(c.connectionId) over (
                        partition by case when c.id like 'event:%' then concat('event:', cast(c.repositoryId as String), ':', c.eventKey)
                            else c.id end
                        order by c.occurredAt desc, c.connectionId) AS chosen
                FROM candidates c
            ), grouped AS MATERIALIZED (
                SELECT p.id AS id, p.eventId AS eventId, p.occurredAt AS occurredAt, p.eventType AS eventType,
                    p.actorId AS actorId, p.permalink AS permalink, p.connectionId AS connectionId, p.repositoryId AS repositoryId
                FROM preferred p WHERE p.connectionId = p.chosen
            """;
    String SELECT_PAGE = """
            ), page AS (
                SELECT grouped.id AS id, MAX(grouped.occurredAt) AS lastOccurredAt FROM grouped grouped
                GROUP BY grouped.id
                HAVING MAX(grouped.occurredAt) < :#{#after.lastOccurredAt()}
                    OR (MAX(grouped.occurredAt) = :#{#after.lastOccurredAt()} AND grouped.id < :#{#after.id()})
                ORDER BY MAX(grouped.occurredAt) DESC, grouped.id DESC
                LIMIT :#{#limit.max()}
            )
            """;

    @Query(CANDIDATES + COUNTED + SELECT_IMPORT + SELECT_PAGE + WORK_PAGE + PAGE_END)
    List<WorkGroup> findWork(
            @Param("scope") ActivityScope scope,
            @Param("eventTypes") Collection<ActivityEventType> eventTypes,
            @Param("range") TimeRange range,
            @Param("after") ActivityWorkCursor after,
            @Param("limit") Limit limit);

    @Query(CANDIDATES + COUNTED + IN_TEAMS + SELECT_IMPORT + SELECT_PAGE + WORK_PAGE + PAGE_END)
    List<WorkGroup> findWorkInTeams(
            @Param("scope") ActivityScope scope,
            @Param("eventTypes") Collection<ActivityEventType> eventTypes,
            @Param("range") TimeRange range,
            @Param("after") ActivityWorkCursor after,
            @Param("limit") Limit limit);

    // Rank only the groups on this page. The same ledger predicates govern totals and occurrences.
    String RECENT = """
            ), ranked AS (
                SELECT g.id AS groupKey, g.occurredAt AS occurredAt, g.eventType AS eventType, g.actorId AS actorId, g.permalink AS permalink,
                    row_number() over (partition by g.id order by g.occurredAt desc, g.eventId desc) AS positionInGroup
                FROM grouped g WHERE g.id IN :groupKeys
            )
            SELECT r.groupKey AS groupKey, r.occurredAt AS occurredAt, r.eventType AS eventType, r.actorId AS actorId, r.permalink AS permalink
            FROM ranked r WHERE r.positionInGroup <= 20
            ORDER BY r.groupKey, r.positionInGroup
            """;

    @Query(CANDIDATES + COUNTED + SELECT_IMPORT + RECENT)
    List<Occurrence> recent(
            @Param("scope") ActivityScope scope,
            @Param("eventTypes") Collection<ActivityEventType> eventTypes,
            @Param("range") TimeRange range,
            @Param("groupKeys") Collection<String> groupKeys);

    @Query(CANDIDATES + COUNTED + IN_TEAMS + SELECT_IMPORT + RECENT)
    List<Occurrence> recentInTeams(
            @Param("scope") ActivityScope scope,
            @Param("eventTypes") Collection<ActivityEventType> eventTypes,
            @Param("range") TimeRange range,
            @Param("groupKeys") Collection<String> groupKeys);

    /** The latest event of each kind, actor and UTC day on each work. An event whose work is not known is in none. */
    @Query(CANDIDATES + COUNTED + SELECT_IMPORT + """
            )
            SELECT g.id AS groupKey, g.connectionId AS connectionId, g.actorId AS actorId, g.eventType AS eventType,
                MAX(g.occurredAt) AS occurredAt
            FROM grouped g WHERE g.id LIKE 'work:%'
            GROUP BY g.id, g.connectionId, g.actorId, g.eventType, floor(extract(epoch from g.occurredAt) / 86400)
            """)
    List<Day> days(
            @Param("scope") ActivityScope scope,
            @Param("eventTypes") Collection<ActivityEventType> eventTypes,
            @Param("range") TimeRange range);

    interface Day {
        String getGroupKey();

        long getConnectionId();

        long getActorId();

        ActivityEventType getEventType();

        Instant getOccurredAt();

        default long work() {
            return Long.parseLong(getGroupKey().substring("work:".length()));
        }
    }

    interface Occurrence {
        String getGroupKey();

        Instant getOccurredAt();

        ActivityEventType getEventType();

        long getActorId();

        @Nullable
        String getPermalink();
    }

    interface WorkGroup {
        String getId();

        long getConnectionId();

        long getRepositoryId();

        Instant getLastOccurredAt();

        Long getPullRequestsOpened();

        Long getPullRequestsMerged();

        Long getPullRequestsClosed();

        Long getApprovals();

        Long getChangeRequests();

        Long getCommentReviews();

        Long getComments();

        Long getCodeComments();

        Long getIssuesOpened();

        Long getIssuesClosed();

        /** The ids of everyone the group's activity counts for, comma separated. */
        String getActorIds();

        default long count(ActivityKind kind) {
            return switch (kind) {
                case PULL_REQUEST_OPENED -> getPullRequestsOpened();
                case PULL_REQUEST_MERGED -> getPullRequestsMerged();
                case PULL_REQUEST_CLOSED -> getPullRequestsClosed();
                case REVIEW_APPROVED -> getApprovals();
                case REVIEW_CHANGES_REQUESTED -> getChangeRequests();
                case REVIEW_COMMENTED -> getCommentReviews();
                case COMMENTED -> getComments();
                case CODE_COMMENTED -> getCodeComments();
                case ISSUE_OPENED -> getIssuesOpened();
                case ISSUE_CLOSED -> getIssuesClosed();
            };
        }
    }
}
