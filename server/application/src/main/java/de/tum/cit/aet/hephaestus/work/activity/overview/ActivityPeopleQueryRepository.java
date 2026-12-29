package de.tum.cit.aet.hephaestus.work.activity.overview;

import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.time.TimeRange;
import de.tum.cit.aet.hephaestus.work.activity.ActivityEvent;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityBreakdownDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityContributorKind;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityCountsDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityCoverageDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityLastWorkDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityRepositoryDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivitySummaryDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityTeamDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.DirectoryWorkDTO.OpenItemDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ReviewerDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.WorkItemDTO.ActivityWorkReferenceDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.WorkItemDTO.WorkItemType;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.ReviewDecision;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserInfoDTO;
import de.tum.cit.aet.hephaestus.work.spi.PublicRepositoryVisibility;
import de.tum.cit.aet.hephaestus.work.workspace.MonitoredRepositoryScope;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

@org.springframework.stereotype.Repository
interface ActivityPeopleQueryRepository extends Repository<ActivityEvent, UUID> {
    /**
     * The workspace's hidden members as actors, read once per query and not once for each event row.
     */
    String HIDDEN_ACTORS = """
        hidden_actors AS MATERIALIZED (
            SELECT u.id FROM member_view h
            JOIN person_view p ON p.account_id = h.account_id AND p.provider_team_id = ''
            JOIN "user" u ON u.provider_id = p.provider_id AND CAST(u.native_id AS text) = p.provider_user_key
            WHERE h.workspace_id = :#{#scope.workspaceId()} AND h.hidden
        )
        """;

    String NOT_HIDDEN = " NOT IN (SELECT id FROM hidden_actors) ";

    /**
     * A person with an account shows on public pages only by their own answer. An unclaimed account never answered:
     * it is hidden while it holds a membership, and otherwise reads as a contributor without an account, so an admin
     * who hides and shows a contributor again leaves them as they were. An answer that has no account
     * counts only without a team, as GitHub and GitLab people have none. The question is personal: a current
     * membership in any workspace counts when the person has not answered.
     */
    String PUBLIC_PERSON = """
              AND u.type = 'USER'
              AND u.id""" + NOT_HIDDEN + """
              AND NOT EXISTS (SELECT 1 FROM activity_automation a
                  WHERE a.workspace_id = :#{#scope.workspaceId()} AND a.user_id = u.id)
              AND NOT EXISTS (SELECT 1 FROM person_view p
                  WHERE p.provider_id = u.provider_id AND p.provider_user_key = CAST(u.native_id AS text)
                      AND (p.account_id IS NOT NULL OR p.provider_team_id = '')
                      AND (p.public_activity = 'HIDDEN' OR (p.public_activity = 'NOT_ANSWERED' AND EXISTS (
                          SELECT 1 FROM member_view asked WHERE asked.account_id = p.account_id AND asked.is_current))))
              AND (:#{#scope.withoutAccount().name()} = 'SHOWN'
                  OR (:#{#scope.withoutAccount().name()} = 'HIDDEN') = EXISTS (SELECT 1 FROM person_view p
                      WHERE p.provider_id = u.provider_id AND p.provider_user_key = CAST(u.native_id AS text)
                          AND p.public_activity = 'SHOWN'))
        """;

    /**
     * Whether event {@code e} has a kind that Activity shows. An event of another kind reveals no one and dates nothing.
     */
    String SHOWN = " e.event_type IN (:#{T(de.tum.cit.aet.hephaestus.work.activity.overview.ActivityKind)"
            + ".storedEventTypes()}) ";

    /** Whether event {@code e} has a kind that a public page shows. */
    String PUBLISHED = " e.event_type IN (:#{T(de.tum.cit.aet.hephaestus.work.activity.overview.ActivityKind)"
            + ".publicStoredEventTypes()}) ";

    String PUBLIC_REPOSITORY_CONDITION = "r.visibility = 'PUBLIC' AND NOT r.is_private";
    String PUBLIC_MONITOR = PublicRepositoryVisibility.MONITOR;
    String MONITOR_AUTHORITY = "EXISTS (SELECT 1 FROM repository_to_monitor rtm WHERE rtm.id = m.id AND "
            + MonitoredRepositoryScope.NATIVE_RTM_R + ")";
    String REPOSITORY_AUTHORITY = "EXISTS (SELECT 1 FROM repository_to_monitor rtm"
            + " WHERE rtm.workspace_id = :#{#scope.workspaceId()} AND rtm.name_with_owner = r.name_with_owner AND "
            + MonitoredRepositoryScope.NATIVE_RTM_R + ")";
    String PUBLIC_REPOSITORY_FILTER =
            " AND (:#{#scope.publicOnly()} = false OR (" + PUBLIC_REPOSITORY_CONDITION + ")) ";
    String PUBLIC_REPOSITORY = " AND " + REPOSITORY_AUTHORITY + PUBLIC_REPOSITORY_FILTER;
    // Inline eligibility so each use can join by identity instead of scanning the whole public cohort.
    String PUBLIC_PEOPLE = "WITH " + HIDDEN_ACTORS + """
        , public_people AS NOT MATERIALIZED (SELECT u.id FROM "user" u WHERE true
        """ + PUBLIC_PERSON + """
        )
        """;
    String NORMALIZED_HEAD = """
        , normalized AS (
            SELECT DISTINCT ON (e.actor_id, e.event_type, e.target_id)
                e.actor_id, e.repository_id, e.event_type, e.target_id, e.occurred_at,
                date_trunc('week', e.occurred_at AT TIME ZONE 'UTC') AT TIME ZONE 'UTC' AS week,
                prr.pull_request_id AS reviewed_id,
                CASE WHEN author.type = 'USER'
        """;
    // Internal activity also leaves out authors the workspace marked as automation. The public count does not: that
    // mark is a staff choice, and a count of one or none would tell a reader the mark on an author they know.
    String INTERNAL_HELPED_AUTHOR = " AND author_machine.user_id IS NULL ";
    String NORMALIZED_HELPED = " THEN pr.author_id END AS helped_id ";
    /**
     * The scope names its repositories, which {@link #findRepositories} read in the same transaction. Joining the
     * monitors again here makes the planner expect one repository, and then it reads the events once per repository.
     */
    String SOURCE_HEAD = """
            FROM activity_event e
            JOIN "user" u ON u.id = e.actor_id
            LEFT JOIN pull_request_review prr ON e.target_type = 'review' AND prr.id = e.target_id
            LEFT JOIN issue pr ON pr.id = prr.pull_request_id
            LEFT JOIN "user" author ON author.id = pr.author_id
            LEFT JOIN activity_automation author_machine ON author_machine.workspace_id = :#{#scope.workspaceId()} AND author_machine.user_id = pr.author_id
            WHERE e.workspace_id = :#{#scope.workspaceId()}
              AND u.type IN ('USER', 'BOT')
              AND EXISTS (SELECT 1 FROM repository r WHERE r.id = e.repository_id AND r.provider_id = u.provider_id)
        """;

    String PUBLIC_SOURCE = """
              AND u.id IN (SELECT id FROM public_people)
              AND""" + PUBLISHED;
    String COUNTED_EVENTS = """
              AND e.repository_id IN (:#{#scope.repositoryIds()})
              AND (:#{#scope.teamIds().isEmpty()} = true OR (
                  EXISTS (SELECT 1 FROM team_membership tm WHERE tm.user_id = u.id AND tm.team_id IN (:#{#scope.teamIds()}))
                  AND EXISTS (SELECT 1 FROM team_repository_permission p
                      WHERE p.repository_id = e.repository_id AND p.team_id IN (:#{#scope.teamIds()}))
                  AND NOT EXISTS (SELECT 1 FROM workspace_team_repository_settings s
                      WHERE s.workspace_id = :#{#scope.workspaceId()} AND s.repository_id = e.repository_id
                        AND s.team_id IN (:#{#scope.teamIds()}) AND s.hidden_from_contributions)
                  AND (e.target_type <> 'review' OR NOT EXISTS (
                      SELECT 1 FROM workspace_team_label_filter f WHERE f.workspace_id = :#{#scope.workspaceId()}
                      AND f.team_id IN (:#{#scope.teamIds()}) AND f.label_id IN (
                          SELECT l.id FROM label l WHERE l.repository_id = e.repository_id)) OR EXISTS (
                      SELECT 1 FROM workspace_team_label_filter f JOIN issue_label il ON il.label_id = f.label_id
                      WHERE f.workspace_id = :#{#scope.workspaceId()} AND f.team_id IN (:#{#scope.teamIds()}) AND il.issue_id = pr.id))
              ))
              AND (e.target_type <> 'review' OR (pr.author_id IS NULL OR pr.author_id <> e.actor_id))
              AND""" + SHOWN;
    String SOURCE_TAIL = " AND (:own = true OR e.actor_id" + NOT_HIDDEN + ")"
            + " AND (:person = 0 OR e.actor_id = :person)\n" + COUNTED_EVENTS;
    String SOURCE = SOURCE_HEAD + PUBLIC_SOURCE + SOURCE_TAIL;
    String INTERNAL_SOURCE = SOURCE_HEAD + SOURCE_TAIL;
    String NORMALIZED_EVENTS_END = """
              AND e.occurred_at >= :#{#range.from()} AND e.occurred_at < :#{#range.to()}
            ORDER BY e.actor_id, e.event_type, e.target_id, e.occurred_at
        )
        """;
    String MARKED_HEAD = """
        , marked AS (
            SELECT n.*,
                row_number() OVER (PARTITION BY actor_id, reviewed_id) AS review_first,
                row_number() OVER (PARTITION BY actor_id, week, reviewed_id) AS week_review_first,
                row_number() OVER (PARTITION BY actor_id, helped_id) AS helped_first,
                row_number() OVER (PARTITION BY actor_id, week) AS week_first
        """;
    String NORMALIZED_TAIL = NORMALIZED_EVENTS_END + MARKED_HEAD;
    // People helped counts every human author of a reviewed pull request in a public repository, as the provider
    // shows them. Counting only authors who chose to show would tell a reader each known author's choice.
    String PUBLIC_EVENTS = PUBLIC_PEOPLE + NORMALIZED_HEAD + NORMALIZED_HELPED + SOURCE + NORMALIZED_EVENTS_END;
    String NORMALIZED = PUBLIC_PEOPLE + NORMALIZED_HEAD + NORMALIZED_HELPED + SOURCE + NORMALIZED_TAIL;

    String INTERNAL_NORMALIZED = "WITH " + HIDDEN_ACTORS + NORMALIZED_HEAD + INTERNAL_HELPED_AUTHOR
            + NORMALIZED_HELPED
            + INTERNAL_SOURCE + NORMALIZED_TAIL;
    String HEADLINE_COUNTS = """
                count(*) FILTER (WHERE event_type = 'PULL_REQUEST_OPENED') AS opened,
                count(*) FILTER (WHERE event_type = 'PULL_REQUEST_MERGED') AS merged,
                count(*) FILTER (WHERE event_type = 'ISSUE_CREATED') AS issues,
                count(*) FILTER (WHERE event_type IN ('COMMENT_CREATED', 'REVIEW_COMMENT_CREATED')) AS comments,
        """;
    String TYPE_COUNTS = """
                count(*) FILTER (WHERE event_type = 'PULL_REQUEST_CLOSED') AS closed,
                count(*) FILTER (WHERE event_type = 'REVIEW_APPROVED') AS approvals,
                count(*) FILTER (WHERE event_type = 'REVIEW_CHANGES_REQUESTED') AS changes,
                count(*) FILTER (WHERE event_type = 'REVIEW_COMMENTED') AS comment_reviews,
                count(*) FILTER (WHERE event_type = 'COMMENT_CREATED') AS discussion_comments,
                count(*) FILTER (WHERE event_type = 'REVIEW_COMMENT_CREATED') AS code_comments,
                count(*) FILTER (WHERE event_type = 'ISSUE_CLOSED') AS issues_closed,
        """;
    String COUNTS = HEADLINE_COUNTS + """
                CASE WHEN grouping(week) = 1
                    THEN count(*) FILTER (WHERE reviewed_id IS NOT NULL AND review_first = 1)
                    ELSE count(*) FILTER (WHERE reviewed_id IS NOT NULL AND week_review_first = 1) END AS reviewed,
                CASE WHEN grouping(week) = 1
                    THEN count(*) FILTER (WHERE helped_id IS NOT NULL AND helped_first = 1)
                    ELSE 0 END AS helped,
                count(*) FILTER (WHERE week_first = 1) AS active_weeks
        """;
    String PERSON_COUNTS = HEADLINE_COUNTS + TYPE_COUNTS + """
                CASE WHEN grouping(repository_id) = 0 THEN count(*) FILTER (WHERE reviewed_id IS NOT NULL AND repo_review_first = 1)
                    WHEN grouping(week) = 1
                    THEN count(*) FILTER (WHERE reviewed_id IS NOT NULL AND review_first = 1)
                    ELSE count(*) FILTER (WHERE reviewed_id IS NOT NULL AND week_review_first = 1) END AS reviewed,
                CASE WHEN grouping(repository_id) = 0 THEN count(*) FILTER (WHERE helped_id IS NOT NULL AND repo_helped_first = 1)
                    WHEN grouping(week) = 1
                    THEN count(*) FILTER (WHERE helped_id IS NOT NULL AND helped_first = 1)
                    ELSE count(*) FILTER (WHERE helped_id IS NOT NULL AND week_helped_first = 1) END AS helped,
                CASE WHEN grouping(repository_id) = 0 THEN count(*) FILTER (WHERE repo_week_first = 1)
                    ELSE count(*) FILTER (WHERE week_first = 1) END AS active_weeks
        """;
    String RESULT_HEAD = """
            ), first_contributions AS (
                SELECT current_actor.actor_id, earliest.first_contribution
                FROM (SELECT DISTINCT actor_id FROM counts WHERE total = 1 AND all_repositories = 1) current_actor
                LEFT JOIN LATERAL (
                    SELECT e.occurred_at AS first_contribution
            """;
    String RESULT_TAIL = """
                    AND e.actor_id = current_actor.actor_id
                    AND (e.event_type IN ('PULL_REQUEST_OPENED', 'ISSUE_CREATED')
                        OR (prr.pull_request_id IS NOT NULL AND e.event_type IN ('REVIEW_APPROVED', 'REVIEW_CHANGES_REQUESTED', 'REVIEW_COMMENTED')))
                    ORDER BY e.occurred_at ASC NULLS LAST
                    LIMIT 1
                ) earliest ON true
            )
            SELECT c.*, u.login, u.name, u.avatar_url, u.html_url,
                CASE WHEN c.total = 1 AND c.all_repositories = 1 THEN first.first_contribution END AS first_contribution,
                u.type = 'BOT' AS bot, actor_machine.user_id IS NOT NULL AS classified
            FROM counts c JOIN "user" u ON u.id = c.actor_id
            LEFT JOIN first_contributions first ON first.actor_id = c.actor_id
            LEFT JOIN activity_automation actor_machine ON actor_machine.workspace_id = :#{#scope.workspaceId()} AND actor_machine.user_id = u.id
            ORDER BY c.actor_id, c.all_repositories DESC, c.total DESC, c.week, c.repository_id
            """;
    String RESULT = RESULT_HEAD + SOURCE + RESULT_TAIL;
    String INTERNAL_RESULT = RESULT_HEAD + INTERNAL_SOURCE + RESULT_TAIL;
    String PEOPLE_COUNTS = """
            FROM normalized n
        ), counts AS (
            SELECT actor_id, week, NULL::bigint AS repository_id, grouping(week) AS total, 1 AS all_repositories,
        """ + COUNTS + """
            FROM marked GROUP BY GROUPING SETS ((actor_id), (actor_id, week))
        """;
    String PEOPLE = NORMALIZED + PEOPLE_COUNTS + RESULT;
    String INTERNAL_PEOPLE = INTERNAL_NORMALIZED + PEOPLE_COUNTS + INTERNAL_RESULT;
    String PERSON_COUNTS_QUERY = """
                , row_number() OVER (PARTITION BY actor_id, week, helped_id) AS week_helped_first,
                row_number() OVER (PARTITION BY actor_id, repository_id, reviewed_id) AS repo_review_first,
                row_number() OVER (PARTITION BY actor_id, repository_id, helped_id) AS repo_helped_first,
                row_number() OVER (PARTITION BY actor_id, repository_id, week) AS repo_week_first
            FROM normalized n
        ), counts AS (
            SELECT actor_id, week, repository_id, grouping(week) AS total, grouping(repository_id) AS all_repositories,
        """ + PERSON_COUNTS + """
            FROM marked GROUP BY GROUPING SETS ((actor_id), (actor_id, week), (actor_id, repository_id))
        """;
    String PERSON = NORMALIZED + PERSON_COUNTS_QUERY + RESULT;
    String INTERNAL_PERSON = INTERNAL_NORMALIZED + PERSON_COUNTS_QUERY + INTERNAL_RESULT;

    default List<CountRow> findPeople(ActivityScope scope, TimeRange range, long person, boolean own) {
        return scope.publicOnly()
                ? findPublicPeople(scope, range, person, own)
                : findInternalPeople(scope, range, person, own);
    }

    @Query(value = INTERNAL_PEOPLE, nativeQuery = true)
    List<CountRow> findInternalPeople(
            @Param("scope") ActivityScope scope,
            @Param("range") TimeRange range,
            @Param("person") long person,
            @Param("own") boolean own);

    @Query(value = PEOPLE, nativeQuery = true)
    List<CountRow> findPublicPeople(
            @Param("scope") ActivityScope scope,
            @Param("range") TimeRange range,
            @Param("person") long person,
            @Param("own") boolean own);

    default List<CountRow> findPerson(ActivityScope scope, TimeRange range, long person, boolean own) {
        return scope.publicOnly()
                ? findPublicPerson(scope, range, person, own)
                : findInternalPerson(scope, range, person, own);
    }

    /** The caller supplies only the current page of members and repositories that every member can read. */
    @Query(value = """
        SELECT person.id AS actorId, w.issue_type AS type, r.name_with_owner AS repository,
            w.number, w.title, w.html_url AS htmlUrl, w.id AS sourceId, w.provider_id AS providerId,
            w.created_at AS openedAt, coalesce(w.is_draft, false) AS draft, w.review_decision AS reviewDecision
        FROM "user" person CROSS JOIN LATERAL (
            SELECT work.* FROM issue work
            WHERE work.repository_id IN (:#{#scope.repositoryIds()}) AND work.state='OPEN'
              AND work.provider_id=person.provider_id AND work.deleted_at IS NULL
              AND ((work.issue_type='PULL_REQUEST' AND work.author_id=person.id)
                OR (work.issue_type='ISSUE' AND EXISTS (
                    SELECT 1 FROM issue_assignee a WHERE a.issue_id=work.id AND a.user_id=person.id)))
            ORDER BY work.updated_at DESC NULLS LAST, work.id DESC LIMIT :limit
        ) w
        JOIN repository r ON r.id=w.repository_id
        WHERE person.id IN (:people)
        ORDER BY person.id, w.updated_at DESC NULLS LAST, w.id DESC
        """, nativeQuery = true)
    List<OpenRow> openByPerson(
            @Param("scope") ActivityScope scope, @Param("people") Collection<Long> people, @Param("limit") int limit);

    interface OpenRow {
        long getActorId();

        String getType();

        String getRepository();

        Integer getNumber();

        String getTitle();

        @Nullable
        String getHtmlUrl();

        long getSourceId();

        long getProviderId();

        @Nullable
        Instant getOpenedAt();

        boolean getDraft();

        @Nullable
        String getReviewDecision();

        default OpenItemDTO item(List<ReviewerDTO> reviewers) {
            String decision = getReviewDecision();
            return new OpenItemDTO(
                    WorkItemType.valueOf(getType()),
                    getRepository(),
                    getNumber(),
                    getTitle(),
                    getHtmlUrl(),
                    reviewers,
                    getOpenedAt(),
                    getDraft(),
                    decision == null ? null : ReviewDecision.valueOf(decision));
        }
    }

    /**
     * The latest activity of each of {@code people}, from the events that the counts read. It does not check who is
     * hidden: {@code people} come from {@link #findPeople} in the same transaction. One index search for each person;
     * sorting the events of the period reads all of them.
     */
    @Query(value = """
        SELECT last.actor_id, last.occurred_at, work.issue_type AS type, work.number, work.title, work.state,
            coalesce(work.is_draft, false) AS draft, work.html_url,
            r.id AS repository_id, r.name_with_owner AS repository_key, r.name AS repository_name
        FROM "user" person CROSS JOIN LATERAL (
            SELECT e.actor_id, e.occurred_at, e.target_type, e.target_id, e.repository_id, prr.pull_request_id
        """ + SOURCE_HEAD + COUNTED_EVENTS + """
              AND e.actor_id = person.id
              AND e.occurred_at >= :#{#range.from()} AND e.occurred_at < :#{#range.to()}
            ORDER BY e.occurred_at DESC, e.id DESC LIMIT 1
        ) last
        LEFT JOIN issue_comment comment ON last.target_type = 'issue_comment' AND comment.id = last.target_id
        LEFT JOIN pull_request_review_comment code_comment
            ON last.target_type = 'review_comment' AND code_comment.id = last.target_id
        LEFT JOIN issue work ON work.deleted_at IS NULL AND work.id = CASE last.target_type
            WHEN 'review' THEN last.pull_request_id
            WHEN 'issue_comment' THEN comment.issue_id
            WHEN 'review_comment' THEN code_comment.pull_request_id
            ELSE last.target_id END
            AND work.repository_id = last.repository_id
        LEFT JOIN repository r ON r.id = work.repository_id
        WHERE person.id IN (:people)
        """, nativeQuery = true)
    List<LastWorkRow> findLastWork(
            @Param("scope") ActivityScope scope,
            @Param("range") TimeRange range,
            @Param("people") Collection<Long> people);

    default Map<Long, ActivityLastWorkDTO> lastWork(ActivityScope scope, TimeRange range, Collection<Long> people) {
        return people.isEmpty()
                ? Map.of()
                : findLastWork(scope, range, people).stream()
                        .collect(Collectors.toMap(LastWorkRow::getActorId, LastWorkRow::lastWork));
    }

    @Query(value = INTERNAL_PERSON, nativeQuery = true)
    List<CountRow> findInternalPerson(
            @Param("scope") ActivityScope scope,
            @Param("range") TimeRange range,
            @Param("person") long person,
            @Param("own") boolean own);

    @Query(value = PERSON, nativeQuery = true)
    List<CountRow> findPublicPerson(
            @Param("scope") ActivityScope scope,
            @Param("range") TimeRange range,
            @Param("person") long person,
            @Param("own") boolean own);

    default List<PersonCount> people(ActivityScope scope, TimeRange range, long person, boolean own) {
        return findPerson(scope, range, person, own).stream()
                .map(row -> new PersonCount(
                        row.person(),
                        row.kind(),
                        row.getTotal() == 1 && row.getAllRepositories() == 1,
                        row.getAllRepositories() == 0 ? row.getRepositoryId() : null,
                        row.getWeek(),
                        row.getFirstContribution(),
                        row.counts(),
                        row.breakdown()))
                .toList();
    }

    @Query(value = """
        SELECT u.id, u.login, u.name, u.avatar_url, u.html_url,
            u.type = 'BOT' AS bot, a.user_id IS NOT NULL AS classified
        FROM "user" u
        LEFT JOIN member_view wm ON wm.workspace_id = :workspace AND wm.account_id IN (SELECT identity_owner.account_id FROM person_view identity_owner WHERE identity_owner.provider_id = u.provider_id AND identity_owner.provider_user_key = CAST(u.native_id AS text) AND identity_owner.provider_team_id = '')
        LEFT JOIN activity_automation a ON a.workspace_id = :workspace AND a.user_id = u.id
        WHERE u.id = :person AND u.type IN ('USER', 'BOT') AND (:own = true OR (NOT coalesce(wm.hidden, false)
          AND NOT EXISTS (SELECT 1 FROM member_view h
              WHERE h.workspace_id = :workspace AND h.hidden AND h.account_id IN (SELECT identity_owner.account_id FROM person_view identity_owner WHERE identity_owner.provider_id = u.provider_id AND identity_owner.provider_user_key = CAST(u.native_id AS text) AND identity_owner.provider_team_id = ''))))
          AND ((:own = true AND wm.account_id IS NOT NULL AND wm.is_current) OR EXISTS (SELECT 1 FROM activity_event e JOIN repository r ON r.id = e.repository_id
              WHERE e.workspace_id = :workspace AND e.actor_id = u.id AND r.provider_id = u.provider_id
                  AND""" + SHOWN + """
                  AND e.repository_id IN (:repositoryIds) AND EXISTS (
                  SELECT 1 FROM repository_to_monitor m WHERE m.workspace_id = :workspace
                      AND m.name_with_owner = r.name_with_owner AND
        """ + MONITOR_AUTHORITY + ")))", nativeQuery = true)
    Optional<ContributorRow> findContributor(
            @Param("workspace") long workspace,
            @Param("person") long userId,
            @Param("own") boolean own,
            @Param("repositoryIds") Collection<Long> repositoryIds);

    /**
     * The person, if they are the reader or they acted in one of {@code repositoryIds}, the repositories the reader may
     * see. Activity in any other repository, or of a kind that Activity does not show, does not reveal that the person
     * exists.
     */
    default Contributor contributor(long workspace, long userId, boolean own, Collection<Long> repositoryIds) {
        // PostgreSQL rejects an empty IN list. No repository has id -1.
        var ids = repositoryIds.isEmpty() ? List.of(-1L) : repositoryIds;
        var row = findContributor(workspace, userId, own, ids)
                .orElseThrow(() -> new EntityNotFoundException("Contributor", userId));
        return new Contributor(row.person(), row.kind());
    }

    @Query(value = PUBLIC_PEOPLE + """
        SELECT u.id, u.login, u.name, u.avatar_url, u.html_url, false AS bot, false AS classified
        FROM "user" u WHERE u.id IN (SELECT id FROM public_people) AND lower(u.login) = lower(:login)
          AND EXISTS (SELECT 1 FROM activity_event e JOIN repository r ON r.id = e.repository_id
            WHERE e.workspace_id = :#{#scope.workspaceId()} AND e.actor_id = u.id
              AND r.provider_id = u.provider_id AND e.repository_id IN (:#{#scope.repositoryIds()})
              AND""" + PUBLISHED + PUBLIC_REPOSITORY + """
          ) ORDER BY u.id LIMIT 2
        """, nativeQuery = true)
    List<ContributorRow> findPublicContributor(@Param("scope") ActivityScope scope, @Param("login") String login);

    @Query(value = """
        SELECT u.id, u.login, u.name, u.avatar_url, u.html_url, false AS bot, false AS classified
        FROM "user" u JOIN member_view h ON h.hidden AND h.account_id IN (SELECT identity_owner.account_id FROM person_view identity_owner WHERE identity_owner.provider_id = u.provider_id AND identity_owner.provider_user_key = CAST(u.native_id AS text) AND identity_owner.provider_team_id = '')
        WHERE h.workspace_id = :workspace AND NOT h.is_current AND u.type = 'USER'
        ORDER BY lower(coalesce(u.name, u.login)), u.id
        """, nativeQuery = true)
    List<ContributorRow> findHiddenContributors(@Param("workspace") long workspace);

    @Query(
            value = """
                    SELECT DISTINCT r.id, r.name_with_owner AS key, r.name FROM repository_to_monitor m
                    JOIN repository r ON r.name_with_owner = m.name_with_owner
                    WHERE m.workspace_id = :workspace AND
                    """ + MONITOR_AUTHORITY + " AND (:publicOnly = false OR ("
                    + PUBLIC_REPOSITORY_CONDITION + " AND " + PUBLIC_MONITOR + """
                    )) AND (EXISTS (
                        SELECT 1 FROM organization o WHERE o.id = :organizationId AND o.provider_id = r.provider_id) OR EXISTS (
                        SELECT 1 FROM activity_event e WHERE e.workspace_id = :workspace AND e.repository_id = r.id
                            AND""" + SHOWN + """
                    ))
                    ORDER BY r.name_with_owner
                    """,
            nativeQuery = true)
    List<RepositoryRow> findRepositories(
            @Param("workspace") long workspace,
            @Param("organizationId") @Nullable Long organizationId,
            @Param("publicOnly") boolean publicOnly,
            @Param("visibilityMaxAgeSeconds") double visibilityMaxAgeSeconds);

    default List<ActivityRepositoryDTO> repositories(long workspace, @Nullable Long organizationId) {
        return dtos(findRepositories(workspace, organizationId, false, 0));
    }

    default List<ActivityRepositoryDTO> publicRepositories(
            long workspace, @Nullable Long organizationId, double visibilityMaxAgeSeconds) {
        return dtos(findRepositories(workspace, organizationId, true, visibilityMaxAgeSeconds));
    }

    private static List<ActivityRepositoryDTO> dtos(List<RepositoryRow> rows) {
        return rows.stream()
                .map(row -> new ActivityRepositoryDTO(row.getId(), row.getKey(), row.getName()))
                .toList();
    }

    @Query(value = """
        WITH RECURSIVE hidden AS (
            SELECT team_id FROM workspace_team_settings WHERE workspace_id = :workspace AND hidden
            UNION
            SELECT t.id FROM team t JOIN hidden h ON t.parent_id = h.team_id
        )
        SELECT t.id, t.slug AS key, t.name, t.parent_id FROM team t
        WHERE t.organization_id = :organizationId AND t.id NOT IN (SELECT team_id FROM hidden)
        ORDER BY t.name, t.slug
        """, nativeQuery = true)
    List<TeamRow> findTeams(@Param("workspace") long workspace, @Param("organizationId") long organizationId);

    default List<ActivityTeamDTO> teams(long workspace, long organizationId, Set<Long> excluded) {
        return findTeams(workspace, organizationId).stream()
                .filter(row -> !excluded.contains(row.getId()))
                .map(row -> new ActivityTeamDTO(row.getId(), row.getKey(), row.getName(), row.getParentId()))
                .toList();
    }

    /**
     * The first event of a kind that the scope shows, in the repositories {@code r} that the end of the query selects.
     * One search of {@code idx_activity_event_repository_first} for each repository and kind: one ordered read over all
     * of them walks the events of the workspace until one matches, or sorts all events of the repositories.
     *
     * <p>A public scope reads every public event, whoever is shown, so a person's choice to hide does not move the date.
     */
    String FIRST_EVENT = """
            SELECT min(first.occurred_at) FROM repository r
            CROSS JOIN unnest(CAST(:#{#scope.storedEventTypes()} AS text[])) AS kind(event_type)
            CROSS JOIN LATERAL (
                SELECT e.occurred_at FROM activity_event e
                WHERE e.repository_id = r.id AND e.workspace_id = :#{#scope.workspaceId()}
                    AND e.event_type = kind.event_type AND e.actor_id IS NOT NULL
                ORDER BY e.occurred_at LIMIT 1
            ) first
            WHERE r.id IN (:#{#scope.repositoryIds()})
        """;

    @Query(value = FIRST_EVENT + PUBLIC_REPOSITORY, nativeQuery = true)
    @Nullable
    Instant findEarliest(@Param("scope") ActivityScope scope);

    @Query(
            value = """
            WITH monitors AS (
                SELECT m.*, (issue_backfill_high_water_mark IS NOT NULL
                    AND pull_request_backfill_high_water_mark IS NOT NULL
                    AND (issue_backfill_high_water_mark = 0 OR issue_backfill_checkpoint <= 0)
                    AND (pull_request_backfill_high_water_mark = 0 OR pull_request_backfill_checkpoint <= 0)) AS complete
                FROM repository_to_monitor m WHERE workspace_id = :#{#scope.workspaceId()}
                    AND EXISTS (SELECT 1 FROM repository r WHERE r.name_with_owner = m.name_with_owner
                        AND r.id IN (:#{#scope.repositoryIds()})
        """ + " AND " + MONITOR_AUTHORITY + PUBLIC_REPOSITORY_FILTER + """
                    )
            )
            SELECT count(*) AS total, count(*) FILTER (WHERE complete) AS complete, (
        """ + FIRST_EVENT + """
                AND EXISTS (SELECT 1 FROM monitors m WHERE m.complete AND m.name_with_owner = r.name_with_owner)
            ) AS since FROM monitors
        """,
            nativeQuery = true)
    CoverageRow findCoverage(@Param("scope") ActivityScope scope);

    default ActivityCoverageDTO coverage(ActivityScope scope) {
        var row = findCoverage(scope);
        return new ActivityCoverageDTO(row.getSince(), row.getComplete(), row.getTotal());
    }

    /** Who acted in the period: reading the actors of all time costs more than the timeline itself. */
    @Query(value = "WITH " + HIDDEN_ACTORS + """
        SELECT u.id FROM "user" u
        WHERE u.type = 'USER' AND u.id""" + NOT_HIDDEN + """
            AND NOT EXISTS (SELECT 1 FROM activity_automation a
                WHERE a.workspace_id = :#{#scope.workspaceId()} AND a.user_id = u.id)
            AND (:#{#scope.teamIds().isEmpty()} = true OR EXISTS (SELECT 1 FROM team_membership tm
                WHERE tm.user_id = u.id AND tm.team_id IN (:#{#scope.teamIds()})))
            AND EXISTS (SELECT 1 FROM activity_event e JOIN repository r ON r.id = e.repository_id
                WHERE e.workspace_id = :#{#scope.workspaceId()} AND e.actor_id = u.id AND""" + SHOWN + """
                    AND e.repository_id IN (:#{#scope.repositoryIds()}) AND r.provider_id = u.provider_id
                    AND e.occurred_at >= :#{#range.from()} AND e.occurred_at < :#{#range.to()})
        """, nativeQuery = true)
    List<Long> findActorIds(@Param("scope") ActivityScope scope, @Param("range") TimeRange range);

    @Query(
            value = "WITH " + HIDDEN_ACTORS + NORMALIZED_HEAD + NORMALIZED_HELPED + SOURCE_HEAD + """
              AND u.type = 'USER'
              AND e.actor_id IN (:#{#scope.actorIds()})
        """ + COUNTED_EVENTS
                    + NORMALIZED_EVENTS_END + """
        SELECT week,
            count(DISTINCT target_id) FILTER (WHERE event_type = 'PULL_REQUEST_OPENED') AS opened,
            count(DISTINCT target_id) FILTER (WHERE event_type = 'PULL_REQUEST_MERGED') AS merged,
            count(DISTINCT reviewed_id) AS reviewed,
            count(DISTINCT target_id) FILTER (WHERE event_type = 'ISSUE_CREATED') AS issues,
            count(DISTINCT (event_type, target_id)) FILTER (WHERE event_type IN ('COMMENT_CREATED', 'REVIEW_COMMENT_CREATED')) AS comments,
        """ + TYPE_COUNTS + """
            grouping(week) AS total
        FROM normalized
        GROUP BY GROUPING SETS ((), (week))
        ORDER BY total DESC, week ASC
        """,
            nativeQuery = true)
    List<SummaryRow> summarize(@Param("scope") ActivityScope scope, @Param("range") TimeRange range);

    interface SummaryRow {
        @Nullable
        Instant getWeek();

        long getOpened();

        long getMerged();

        long getReviewed();

        long getIssues();

        long getComments();

        int getClosed();

        int getApprovals();

        int getChanges();

        int getCommentReviews();

        int getDiscussionComments();

        int getCodeComments();

        int getIssuesClosed();

        default ActivitySummaryDTO.ActivitySummaryCount toCount() {
            return new ActivitySummaryDTO.ActivitySummaryCount(
                    getWeek(),
                    getOpened(),
                    getMerged(),
                    getReviewed(),
                    getIssues(),
                    getComments(),
                    new ActivityBreakdownDTO(
                            getClosed(),
                            getApprovals(),
                            getChanges(),
                            getCommentReviews(),
                            getDiscussionComments(),
                            getCodeComments(),
                            getIssuesClosed()));
        }
    }

    /** The repositories in which Hephaestus stores work of {@code :person}. */
    String STORED_WORK = """
        SELECT c.repository_id FROM git_commit c WHERE c.author_id = :person OR c.committer_id = :person
        UNION ALL
        SELECT c.repository_id FROM commit_contributor cc JOIN git_commit c ON c.id = cc.commit_id WHERE cc.user_id = :person
        UNION ALL
        SELECT i.repository_id FROM issue i WHERE i.author_id = :person
        UNION ALL
        SELECT i.repository_id FROM issue_comment ic JOIN issue i ON i.id = ic.issue_id WHERE ic.author_id = :person
        UNION ALL
        SELECT i.repository_id FROM pull_request_review prr JOIN issue i ON i.id = prr.pull_request_id WHERE prr.author_id = :person
        UNION ALL
        SELECT i.repository_id FROM pull_request_review_comment prc JOIN issue i ON i.id = prc.pull_request_id WHERE prc.author_id = :person
        UNION ALL
        SELECT i.repository_id FROM pull_request_review_thread prt JOIN issue i ON i.id = prt.pull_request_id WHERE prt.resolved_by_id = :person
        """;

    /**
     * Whether an admin of the workspace may mark the person as automation or record their objection to public activity:
     * they have an act that Activity shows, a membership, an earlier mark that the admin must be able to undo, or work
     * that is stored from a repository the workspace monitors. The stored work counts because a person can object before
     * Activity shows anything of them.
     */
    @Query(
            value = "SELECT EXISTS (SELECT 1 FROM activity_event e"
                    + " WHERE e.workspace_id = :workspace AND e.actor_id = :person AND " + SHOWN + """
            )
            OR EXISTS (SELECT 1 FROM member_view m WHERE m.workspace_id = :workspace AND m.account_id IN (SELECT identity_owner.account_id FROM person_view identity_owner JOIN "user" member_actor ON identity_owner.provider_id = member_actor.provider_id AND identity_owner.provider_user_key = CAST(member_actor.native_id AS text) AND identity_owner.provider_team_id = '' WHERE member_actor.id = :person))
            OR EXISTS (SELECT 1 FROM activity_automation a WHERE a.workspace_id = :workspace AND a.user_id = :person)
            OR EXISTS (SELECT 1 FROM (
        """ + STORED_WORK
                    + """
            ) stored JOIN repository r ON r.id = stored.repository_id
            JOIN repository_to_monitor rtm ON rtm.workspace_id = :workspace AND rtm.name_with_owner = r.name_with_owner
            WHERE
        """ + MonitoredRepositoryScope.NATIVE_RTM_R + ")",
            nativeQuery = true)
    boolean canClassify(@Param("workspace") long workspace, @Param("person") long userId);

    interface RepositoryRow {
        long getId();

        String getKey();

        String getName();
    }

    interface TeamRow extends RepositoryRow {
        @Nullable
        Long getParentId();
    }

    interface CoverageRow {
        @Nullable
        Instant getSince();

        long getComplete();

        long getTotal();
    }

    interface ContributorRow {
        long getId();

        String getLogin();

        @Nullable
        String getName();

        String getAvatarUrl();

        String getHtmlUrl();

        boolean getBot();

        boolean getClassified();

        default ActivityContributorKind kind() {
            return ActivityContributorKind.of(getBot(), getClassified());
        }

        default UserInfoDTO person() {
            return new UserInfoDTO(
                    getId(),
                    getLogin(),
                    getAvatarUrl(),
                    Objects.requireNonNullElse(getName(), getLogin()),
                    getHtmlUrl());
        }
    }

    interface CountRow {
        long getActorId();

        String getLogin();

        @Nullable
        String getName();

        String getAvatarUrl();

        String getHtmlUrl();

        boolean getBot();

        boolean getClassified();

        default ActivityContributorKind kind() {
            return ActivityContributorKind.of(getBot(), getClassified());
        }

        int getTotal();

        int getAllRepositories();

        @Nullable
        Long getRepositoryId();

        @Nullable
        Instant getWeek();

        @Nullable
        Instant getFirstContribution();

        long getOpened();

        long getMerged();

        long getReviewed();

        long getHelped();

        long getIssues();

        long getComments();

        long getActiveWeeks();

        int getClosed();

        int getApprovals();

        int getChanges();

        int getCommentReviews();

        int getDiscussionComments();

        int getCodeComments();

        int getIssuesClosed();

        default UserInfoDTO person() {
            return new UserInfoDTO(
                    getActorId(),
                    getLogin(),
                    getAvatarUrl(),
                    Objects.requireNonNullElse(getName(), getLogin()),
                    getHtmlUrl());
        }

        default ActivityCountsDTO counts() {
            return new ActivityCountsDTO(
                    getOpened() + getReviewed() + getIssues(),
                    getOpened(),
                    getMerged(),
                    getReviewed(),
                    getHelped(),
                    getIssues(),
                    getComments(),
                    getActiveWeeks());
        }

        default ActivityBreakdownDTO breakdown() {
            return new ActivityBreakdownDTO(
                    getClosed(),
                    getApprovals(),
                    getChanges(),
                    getCommentReviews(),
                    getDiscussionComments(),
                    getCodeComments(),
                    getIssuesClosed());
        }
    }

    interface LastWorkRow {
        long getActorId();

        Instant getOccurredAt();

        @Nullable
        String getType();

        int getNumber();

        String getTitle();

        String getState();

        boolean getDraft();

        @Nullable
        String getHtmlUrl();

        long getRepositoryId();

        String getRepositoryKey();

        String getRepositoryName();

        /** Without a type there is no work, and no other column of it is read. */
        default ActivityLastWorkDTO lastWork() {
            String type = getType();
            return new ActivityLastWorkDTO(
                    getOccurredAt(),
                    type == null
                            ? null
                            : ActivityWorkReferenceDTO.of(
                                    type,
                                    getNumber(),
                                    getTitle(),
                                    getState(),
                                    getDraft(),
                                    getHtmlUrl(),
                                    new ActivityRepositoryDTO(
                                            getRepositoryId(), getRepositoryKey(), getRepositoryName())));
        }
    }

    record Contributor(UserInfoDTO person, ActivityContributorKind kind) {}

    record PersonCount(
            UserInfoDTO person,
            ActivityContributorKind kind,
            boolean total,
            @Nullable Long repository,
            @Nullable Instant week,
            @Nullable Instant firstContribution,
            ActivityCountsDTO counts,
            ActivityBreakdownDTO breakdown) {}
}
