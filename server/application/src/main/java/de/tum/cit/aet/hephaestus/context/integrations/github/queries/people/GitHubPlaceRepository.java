package de.tum.cit.aet.hephaestus.context.integrations.github.queries.people;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.place.StoredAccount;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * GitHub's organizations and teams, which the workspaces of one server share. Each query starts from the organizations
 * that the workspace connected, so an id from a request reaches nothing else.
 */
@Transactional(readOnly = true)
interface GitHubPlaceRepository extends Repository<ProviderUser, Long> {
    interface Reader extends StoredAccount {
        long getRepositoryId();

        @Nullable
        String getPermission();

        @Nullable
        Long getTeamId();
    }

    @Query(value = """
        SELECT DISTINCT r.id AS repositoryId, NULLIF(c.permission,'UNKNOWN') AS permission,
            (SELECT min(t.team_id) FROM github.team_repository t JOIN github.team_member member ON member.team_id=t.team_id
                WHERE t.repository_id=r.id AND member.user_id=u.id AND t.team_id=ANY(CAST(:teams AS bigint[]))) AS teamId,
        """ + StoredAccount.COLUMNS + """
        FROM github.connected_repository m
        JOIN github.repository r ON r.server_id=m.server_id AND r.native_id=m.native_id
        JOIN github.repository_access a ON a.workspace_id=m.workspace_id AND a.connected_repository_id=m.id AND a.server_id=m.server_id
        JOIN public.provider_user u ON u.server_id=a.server_id AND u.native_number=a.reader_native_id
        LEFT JOIN github.repository_collaborator c ON c.repository_id=r.id AND c.user_id=u.id
        WHERE m.workspace_id=:workspaceId AND r.id=ANY(CAST(:repositories AS bigint[]))
          AND m.unavailable_since IS NULL AND u.type IN ('USER','BOT')
        """, nativeQuery = true)
    List<Reader> readers(long workspaceId, Long[] repositories, Long[] teams);

    interface Organization {
        long getId();

        long getNativeId();

        long getServerId();

        long getConnectionId();

        String getLogin();

        @Nullable
        String getName();

        @Nullable
        String getAvatarUrl();

        boolean getMine();
    }

    @Query(value = "WITH" + " " + StoredAccount.READER + """
        SELECT o.id AS id, o.native_id AS nativeId, o.server_id AS serverId, w.connection_id AS connectionId,
            o.login AS login, o.name AS name, o.avatar_url AS avatarUrl,
            EXISTS (SELECT 1 FROM github.organization_member m
                WHERE m.organization_id = o.id AND m.user_id IN (SELECT id FROM reader)) AS mine
        FROM github.workspace_organization w JOIN github.organization o ON o.id = w.organization_id
        WHERE w.workspace_id = :workspaceId AND w.connection_id IS NOT NULL
        ORDER BY w.connection_id, o.id
        """, nativeQuery = true)
    List<Organization> organizations(long workspaceId, long accountId);

    interface Team {
        long getId();

        long getOrganizationId();

        @Nullable
        Long getParentId();

        String getName();

        String getSlug();

        boolean getMine();
    }

    /**
     * A hidden team takes all its subteams with it. A secret team that the reader is not in takes the subteams that the
     * reader is not in. An owner of the organization sees its secret teams, as on GitHub.
     */
    @Query(value = "WITH RECURSIVE" + " " + StoredAccount.READER + """
        , mine (id) AS (
            SELECT m.team_id FROM github.team_member m WHERE m.user_id IN (SELECT id FROM reader)
        ), connected AS (
            SELECT t.id, t.parent_id, t.privacy, t.organization_id FROM github.workspace_organization w
            JOIN github.team t ON t.organization_id = w.organization_id
            WHERE w.workspace_id = :workspaceId AND w.connection_id IS NOT NULL
        ), excluded (id, hidden) AS (
            SELECT t.id, NOT :hiddenToo AND COALESCE(s.hidden, FALSE) FROM connected t
            LEFT JOIN github.workspace_team s ON s.team_id = t.id AND s.workspace_id = :workspaceId
            WHERE (NOT :hiddenToo AND s.hidden) OR (t.privacy = 'SECRET' AND t.id NOT IN (SELECT id FROM mine)
                AND NOT EXISTS (SELECT 1 FROM github.organization_member o WHERE o.organization_id = t.organization_id
                    AND o.role = 'ADMIN' AND o.user_id IN (SELECT id FROM reader)))
            UNION
            SELECT t.id, e.hidden FROM connected t JOIN excluded e ON t.parent_id = e.id
            WHERE e.hidden OR t.id NOT IN (SELECT id FROM mine)
        )
        SELECT t.id AS id, t.organization_id AS organizationId, t.parent_id AS parentId, t.name AS name, t.slug AS slug,
            t.id IN (SELECT id FROM mine) AS mine
        FROM connected c JOIN github.team t ON t.id = c.id WHERE t.id NOT IN (SELECT id FROM excluded)
        ORDER BY t.organization_id, t.slug, t.id
        """, nativeQuery = true)
    List<Team> teams(long workspaceId, long accountId, boolean hiddenToo);

    interface Held extends StoredAccount {
        boolean getInTeam();

        long getPlaceId();

        @Nullable
        String getRole();
    }

    @Query(value = """
        WITH held AS (
            SELECT FALSE AS in_team, m.organization_id AS place_id, m.user_id, m.role FROM github.organization_member m
            JOIN github.workspace_organization w ON w.organization_id = m.organization_id AND w.workspace_id = :workspaceId
            WHERE m.organization_id = ANY(CAST(:organizations AS bigint[]))
            UNION ALL
            SELECT TRUE, m.team_id, m.user_id, m.role FROM github.team_member m
            JOIN github.team t ON t.id = m.team_id
            JOIN github.workspace_organization w ON w.organization_id = t.organization_id AND w.workspace_id = :workspaceId
            WHERE m.team_id = ANY(CAST(:teams AS bigint[]))
        )
        SELECT h.in_team AS inTeam, h.place_id AS placeId, h.role AS role,""" + StoredAccount.COLUMNS + """
        FROM held h JOIN public.provider_user u ON u.id = h.user_id WHERE u.type IN ('USER', 'BOT')
        """, nativeQuery = true)
    List<Held> members(long workspaceId, Long[] organizations, Long[] teams);

    /** GitHub names the members of the teams below a team as its members, so there is nobody to leave out. */
    @Query(value = """
        SELECT DISTINCT m.user_id FROM github.team_member m JOIN github.team t ON t.id = m.team_id
        JOIN github.workspace_organization w ON w.organization_id = t.organization_id AND w.workspace_id = :workspaceId
        JOIN public.provider_user u ON u.id = m.user_id AND u.type = 'USER'
        WHERE m.team_id = ANY(CAST(:teams AS bigint[]))
        """, nativeQuery = true)
    Set<Long> ownMembers(long workspaceId, Long[] teams);

    @Query(value = """
        WITH issues AS (
            SELECT id, author_id, state FROM github.issue
            WHERE deleted_at IS NULL AND repository_id = ANY(CAST(:issues AS bigint[]))
        ), changes AS (
            SELECT id, author_id, state FROM github.pull_request
            WHERE deleted_at IS NULL AND repository_id = ANY(CAST(:changes AS bigint[]))
        ), submitted AS (
            SELECT r.id, r.pull_request_id, r.author_id FROM changes w
            JOIN github.review r ON r.pull_request_id = w.id WHERE r.state NOT IN ('PENDING','UNKNOWN')
        ), actor (id) AS (
            SELECT author_id FROM issues
            UNION SELECT author_id FROM changes
            UNION SELECT c.author_id FROM issues w JOIN github.comment c ON c.issue_id = w.id
            UNION SELECT c.author_id FROM changes w JOIN github.comment c ON c.pull_request_id = w.id
            UNION SELECT author_id FROM submitted
            UNION SELECT c.author_id FROM submitted r JOIN github.review_comment c
                ON c.review_id = r.id AND c.pull_request_id = r.pull_request_id
            UNION SELECT a.user_id FROM issues w JOIN github.issue_assignee a ON a.issue_id = w.id WHERE w.state = 'OPEN'
            UNION SELECT a.user_id FROM changes w JOIN github.pull_request_assignee a ON a.pull_request_id = w.id
                WHERE w.state = 'OPEN'
            UNION SELECT q.user_id FROM changes w JOIN github.requested_reviewer q ON q.pull_request_id = w.id
                WHERE w.state = 'OPEN'
        )
        SELECT""" + StoredAccount.COLUMNS + """
        FROM actor JOIN public.provider_user u ON u.id = actor.id WHERE u.type IN ('USER', 'BOT')
        """, nativeQuery = true)
    List<StoredAccount> actors(long workspaceId, Long[] issues, Long[] changes);

    interface TeamRequest {
        long getWorkId();

        long getRepositoryId();

        long getTeamId();

        String getTeam();

        @Nullable
        Long getConnectionId();
    }

    @Query(value = """
        SELECT DISTINCT p.id AS workId, p.repository_id AS repositoryId, t.id AS teamId, t.name AS team,
            w.connection_id AS connectionId
        FROM github.team_member m JOIN github.team t ON t.id = m.team_id
        JOIN github.workspace_organization w ON w.organization_id = t.organization_id AND w.workspace_id = :workspaceId
        JOIN github.requested_team q ON q.team_id = t.id
        JOIN github.pull_request p ON p.id = q.pull_request_id AND p.state = 'OPEN' AND p.deleted_at IS NULL
        WHERE m.user_id = ANY(CAST(:users AS bigint[])) AND NOT EXISTS (
            SELECT 1 FROM github.review v WHERE v.pull_request_id = p.id AND NOT v.is_dismissed
              AND v.author_id = ANY(CAST(:users AS bigint[])) AND v.state IN ('APPROVED','CHANGES_REQUESTED'))
        ORDER BY t.name, t.id, p.id
        """, nativeQuery = true)
    List<TeamRequest> teamRequests(long workspaceId, Long[] users);

    interface TeamRepository {
        long getTeamId();

        long getRepositoryId();
    }

    @Query(value = """
        SELECT p.team_id AS teamId, p.repository_id AS repositoryId FROM github.team_repository p
        WHERE p.team_id = ANY(CAST(:teams AS bigint[])) AND EXISTS (
            SELECT 1 FROM github.repository r JOIN github.connected_repository c
              ON c.server_id = r.server_id AND c.native_id = r.native_id
            WHERE r.id = p.repository_id AND c.workspace_id = :workspaceId)
        ORDER BY p.team_id
        """, nativeQuery = true)
    List<TeamRepository> repositoriesOf(long workspaceId, Long[] teams);

    @Query(
            value = "SELECT s.team_id FROM github.workspace_team s WHERE s.workspace_id = :workspaceId AND s.hidden",
            nativeQuery = true)
    Set<Long> hidden(long workspaceId);

    /** Returns 0 if the workspace did not connect the organization of the team. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        INSERT INTO github.workspace_team (workspace_id, team_id, hidden)
        SELECT w.workspace_id, t.id, :hidden FROM github.team t
        JOIN github.workspace_organization w ON w.organization_id = t.organization_id
        WHERE t.id = :teamId AND w.workspace_id = :workspaceId
        ON CONFLICT (workspace_id, team_id) DO UPDATE SET hidden = EXCLUDED.hidden
        """, nativeQuery = true)
    int hide(long workspaceId, long teamId, boolean hidden);
}
