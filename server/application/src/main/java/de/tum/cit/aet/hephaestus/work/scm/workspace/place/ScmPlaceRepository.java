package de.tum.cit.aet.hephaestus.work.scm.workspace.place;

import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewcomment.PullRequestReviewCommentRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** Who is in an organization or a team of the shared mirror. The caller proves that the workspace may name each id. */
interface ScmPlaceRepository extends Repository<User, Long> {
    /** The account that linked this one, also of a person who left or is being removed: the caller withholds by it. */
    String ACCOUNT = """
            u.id AS userId, u.provider_id AS providerId, u.login AS login, u.name AS name,
            u.avatar_url AS avatarUrl, u.html_url AS htmlUrl,
            (u.type = 'BOT' OR EXISTS (SELECT 1 FROM activity_automation machine
                WHERE machine.workspace_id = :workspaceId AND machine.user_id = u.id)) AS automated,
            (SELECT i.account_id FROM standing_link_view i WHERE i.provider_id = u.provider_id AND i.provider_team_id = ''
                AND i.provider_user_key = CAST(u.native_id AS text)) AS accountId
        """;

    interface Account {
        long getUserId();

        long getProviderId();

        String getLogin();

        @Nullable
        String getName();

        @Nullable
        String getAvatarUrl();

        @Nullable
        String getHtmlUrl();

        boolean getAutomated();

        @Nullable
        Long getAccountId();
    }

    interface Held extends Account {
        boolean getRoot();

        long getPlaceId();

        @Nullable
        String getNativeRole();

        @Nullable
        String getOrigin();

        /** The provider's own id of the group. */
        @Nullable
        Long getGrantedBy();

        @Nullable
        Instant getExpiresAt();
    }

    interface PlaceId {
        boolean getRoot();

        long getPlaceId();
    }

    String HELD = """
        WITH held AS (
            SELECT TRUE AS root, organization_id AS place_id, user_id, native_role, membership_origin AS origin,
                granted_by_group_id, expires_at FROM organization_membership
            UNION ALL
            SELECT FALSE, team_id, user_id, native_role, membership_origin, granted_by_group_id, expires_at
            FROM team_membership
            UNION ALL
            SELECT FALSE, team_id, user_id, native_role, 'INHERITED', granted_by_group_id, expires_at
            FROM team_inherited_member
        )
        """;
    // The provider ends a membership at its date. The next sync only removes the row.
    String CURRENT = " (h.expires_at IS NULL OR h.expires_at > now()) ";

    @Query(
            value = HELD + "SELECT h.root AS root, h.place_id AS placeId, h.native_role AS nativeRole,"
                    + " h.origin AS origin, h.granted_by_group_id AS grantedBy, h.expires_at AS expiresAt, " + ACCOUNT
                    + """
        FROM held h JOIN "user" u ON u.id = h.user_id
        WHERE ((h.root AND h.place_id = ANY(CAST(:organizations AS bigint[])))
            OR (NOT h.root AND h.place_id = ANY(CAST(:teams AS bigint[]))))
          AND u.type IN ('USER', 'BOT') AND""" + CURRENT,
            nativeQuery = true)
    List<Held> members(long workspaceId, Long[] organizations, Long[] teams);

    /** The organizations and teams that hold one of these accounts. */
    @Query(value = HELD + """
        SELECT DISTINCT h.root AS root, h.place_id AS placeId
        FROM held h JOIN "user" u ON u.id = h.user_id
        JOIN standing_link_view i ON i.provider_id = u.provider_id AND i.provider_team_id = ''
            AND i.provider_user_key = CAST(u.native_id AS text)
        JOIN member_view m ON m.account_id = i.account_id AND m.workspace_id = :workspaceId AND m.is_current
        WHERE m.account_id = :accountId AND u.type = 'USER' AND""" + CURRENT, nativeQuery = true)
    List<PlaceId> placesOf(long workspaceId, long accountId);

    /** Who acted in these repositories, or stands on their open work. */
    @Query(value = """
        WITH open_work AS (
            SELECT id, author_id FROM issue
            WHERE state='OPEN' AND deleted_at IS NULL
              AND ((issue_type='ISSUE' AND repository_id=ANY(CAST(:issues AS bigint[])))
                OR (issue_type='PULL_REQUEST' AND repository_id=ANY(CAST(:changes AS bigint[]))))
        ), actor AS (
            SELECT e.actor_id AS id FROM activity_event e
            LEFT JOIN issue_comment note ON e.target_type='issue_comment' AND note.id=e.target_id
            LEFT JOIN issue parent ON parent.id=note.issue_id AND parent.repository_id=e.repository_id
            WHERE e.workspace_id = :workspaceId AND e.connection_id=:connectionId
              AND ((e.repository_id=ANY(CAST(:issues AS bigint[])) AND (e.target_type='issue' OR parent.issue_type='ISSUE'))
                OR (e.repository_id=ANY(CAST(:changes AS bigint[])) AND
                    (e.target_type IN ('pull_request','review','review_comment') OR parent.issue_type='PULL_REQUEST')))
              AND (e.target_type <> 'review_comment' OR EXISTS (
                  SELECT 1 FROM pull_request_review_comment c WHERE c.id=e.target_id AND
        """ + PullRequestReviewCommentRepository.SUBMITTED + """
              ))
            UNION SELECT w.author_id FROM open_work w
            UNION SELECT a.user_id FROM open_work w JOIN issue_assignee a ON a.issue_id = w.id
            UNION SELECT q.user_id FROM open_work w JOIN pull_request_requested_reviewers q ON q.pull_request_id = w.id
        )
        SELECT""" + " " + ACCOUNT + """
        FROM actor JOIN "user" u ON u.id = actor.id WHERE u.type IN ('USER', 'BOT')
        """, nativeQuery = true)
    List<Account> actors(long workspaceId, long connectionId, Long[] issues, Long[] changes);

    /** These stored accounts. An account whose person was erased is left out. */
    @Query(value = "SELECT" + " " + ACCOUNT + """
        FROM "user" u WHERE u.id = ANY(CAST(:users AS bigint[])) AND u.type IN ('USER', 'BOT')
          AND u.login IS NOT NULL AND NOT public.person_identity_erased(u.provider_id, CAST(u.native_id AS text), '')
        """, nativeQuery = true)
    List<Account> accounts(long workspaceId, Long[] users);

    /** The stored accounts that these current members linked. */
    @Query(value = """
        SELECT u.id FROM "user" u
        JOIN standing_link_view i ON i.provider_id = u.provider_id AND i.provider_team_id = ''
            AND i.provider_user_key = CAST(u.native_id AS text)
        JOIN member_view m ON m.account_id = i.account_id AND m.workspace_id = :workspaceId AND m.is_current
        WHERE m.account_id = ANY(CAST(:accountIds AS bigint[]))
        """, nativeQuery = true)
    Set<Long> linked(long workspaceId, Long[] accountIds);

    interface TeamRepositoryId {
        long getTeamId();

        long getRepositoryId();
    }

    @Query(value = """
        SELECT p.team_id AS teamId, p.repository_id AS repositoryId FROM team_repository_permission p
        WHERE p.team_id = ANY(CAST(:teams AS bigint[])) AND EXISTS (
            SELECT 1 FROM repository r JOIN repository_to_monitor m
              ON m.provider_id = r.provider_id AND m.native_id = r.native_id
            WHERE r.id = p.repository_id AND m.workspace_id = :workspaceId)
        ORDER BY p.team_id
        """, nativeQuery = true)
    List<TeamRepositoryId> repositoriesOf(long workspaceId, Long[] teams);
}
