package de.tum.cit.aet.hephaestus.context.integrations.gitlab.queries.people;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.place.StoredAccount;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * GitLab's groups, which the workspaces of one server share. Each query starts from the groups that the workspace
 * connected, so an id from a request reaches nothing else.
 */
@Transactional(readOnly = true)
interface GitLabPlaceRepository extends Repository<ProviderUser, Long> {
    /** The connected groups and every group below them, once for each connection that reaches it. */
    String TREE = """
        tree (id, connection_id) AS (
            SELECT w.group_id, w.connection_id FROM gitlab.workspace_group w
            WHERE w.workspace_id = :workspaceId AND w.connection_id IS NOT NULL
            UNION
            SELECT g.id, t.connection_id FROM gitlab."group" g JOIN tree t ON g.parent_group_id = t.id
        )
        """;

    /** GitLab ends a membership at its date. The next sync only removes the row. */
    String CURRENT = " (m.expires_at IS NULL OR m.expires_at > now()) AND m.access_level IS DISTINCT FROM 'NO_ACCESS' ";

    interface Group {
        long getId();

        long getNativeId();

        long getServerId();

        long getConnectionId();

        @Nullable
        Long getParentId();

        String getPath();

        @Nullable
        String getName();

        @Nullable
        String getAvatarUrl();

        boolean getMine();
    }

    /** A hidden group takes everything inside it along. */
    @Query(value = "WITH RECURSIVE" + " " + StoredAccount.READER + "," + TREE + """
        , excluded (id) AS (
            SELECT s.group_id FROM gitlab.workspace_group_settings s
            WHERE s.workspace_id = :workspaceId AND s.hidden AND NOT :hiddenToo
            UNION
            SELECT g.id FROM gitlab."group" g JOIN excluded e ON g.parent_group_id = e.id
        )
        SELECT g.id AS id, g.native_id AS nativeId, g.server_id AS serverId, t.connection_id AS connectionId,
            g.parent_group_id AS parentId, g.full_path AS path, g.name AS name, g.avatar_url AS avatarUrl,
            EXISTS (SELECT 1 FROM gitlab.group_member m WHERE m.group_id = g.id
                AND m.user_id IN (SELECT id FROM reader) AND""" + CURRENT + """
            ) AS mine
        FROM tree t JOIN gitlab."group" g ON g.id = t.id
        WHERE g.id NOT IN (SELECT id FROM excluded)
        ORDER BY g.full_path, g.id, t.connection_id
        """, nativeQuery = true)
    List<Group> groups(long workspaceId, long accountId, boolean hiddenToo);

    interface Held extends StoredAccount {
        long getGroupId();

        @Nullable
        String getAccessLevel();

        String getOrigin();

        @Nullable
        Long getFromGroupId();

        @Nullable
        Instant getExpiresAt();
    }

    @Query(value = """
        WITH members AS (
            SELECT pm.*, p.server_id, c.connection_id
            FROM gitlab.connected_project c JOIN gitlab.project p ON p.server_id=c.server_id AND p.native_id=c.native_id
            JOIN gitlab.project_member pm ON pm.project_id=p.id
            WHERE c.workspace_id=:workspaceId AND p.id=ANY(CAST(:projects AS bigint[])) AND c.unavailable_since IS NULL
        )
        SELECT DISTINCT m.project_id AS groupId,m.access_level AS accessLevel,m.origin AS origin,m.expires_at AS expiresAt,
            source.id AS fromGroupId,
        """ + StoredAccount.COLUMNS + """
        FROM members m JOIN public.provider_user u ON u.id=m.user_id AND u.server_id=m.server_id
        LEFT JOIN gitlab."group" source ON source.connection_id=m.connection_id AND source.server_id=m.server_id
            AND source.native_id=m.from_group_native_id
        WHERE u.type IN ('USER','BOT') AND""" + CURRENT, nativeQuery = true)
    List<Held> projectMembers(long workspaceId, Long[] projects);

    /** A person can be in a group in several ways. The highest level is the one that counts, and then the direct way. */
    @Query(
            value = "WITH RECURSIVE" + " " + TREE + """
        , members AS (
            SELECT gm.*, g.server_id, g.connection_id
            FROM gitlab.group_member gm JOIN gitlab."group" g ON g.id = gm.group_id
            WHERE gm.group_id = ANY(CAST(:groups AS bigint[])) AND gm.group_id IN (SELECT id FROM tree)
        ), held AS (
            SELECT DISTINCT ON (m.group_id, m.user_id) m.group_id, m.user_id, m.access_level, m.origin, m.expires_at,
                source.id AS from_group_id
            FROM members m
            LEFT JOIN gitlab."group" source ON source.connection_id = m.connection_id AND source.server_id = m.server_id
                AND source.native_id = m.from_group_native_id
            WHERE""" + CURRENT + """
            ORDER BY m.group_id, m.user_id,
                CASE m.access_level WHEN 'ADMIN' THEN 60 WHEN 'OWNER' THEN 50 WHEN 'MAINTAINER' THEN 40
                    WHEN 'DEVELOPER' THEN 30 WHEN 'REPORTER' THEN 20 WHEN 'PLANNER' THEN 15 WHEN 'GUEST' THEN 10
                    WHEN 'MINIMAL_ACCESS' THEN 5 ELSE 0 END DESC,
                CASE m.origin WHEN 'DIRECT' THEN 0 WHEN 'INVITED' THEN 1 WHEN 'INHERITED' THEN 2 ELSE 3 END
        )
        SELECT h.group_id AS groupId, h.access_level AS accessLevel, h.origin AS origin, h.expires_at AS expiresAt,
            h.from_group_id AS fromGroupId,""" + StoredAccount.COLUMNS + """
        FROM held h JOIN public.provider_user u ON u.id = h.user_id WHERE u.type IN ('USER', 'BOT')
        """,
            nativeQuery = true)
    List<Held> members(long workspaceId, Long[] groups);

    @Query(value = "WITH RECURSIVE" + " " + TREE + """
        SELECT p.id FROM gitlab.project p
        WHERE p.group_id = ANY(CAST(:groups AS bigint[])) AND p.group_id IN (SELECT id FROM tree)
        """, nativeQuery = true)
    Set<Long> projects(long workspaceId, Long[] groups);

    @Query(value = "WITH RECURSIVE" + " " + TREE + """
        SELECT DISTINCT m.user_id FROM gitlab.group_member m
        JOIN public.provider_user u ON u.id = m.user_id AND u.type = 'USER'
        WHERE m.group_id = ANY(CAST(:groups AS bigint[])) AND m.group_id IN (SELECT id FROM tree)
            AND m.origin <> 'INHERITED' AND""" + CURRENT, nativeQuery = true)
    Set<Long> ownMembers(long workspaceId, Long[] groups);

    /** A confidential issue is never shown, so nobody is named for it. */
    @Query(value = """
        WITH issues AS (
            SELECT id, author_id, state FROM gitlab.issue
            WHERE deleted_at IS NULL AND NOT confidential AND project_id = ANY(CAST(:issues AS bigint[]))
        ), changes AS (
            SELECT id, author_id, state FROM gitlab.merge_request
            WHERE deleted_at IS NULL AND project_id = ANY(CAST(:changes AS bigint[]))
        ), actor (id) AS (
            SELECT author_id FROM issues
            UNION SELECT author_id FROM changes
            UNION SELECT n.author_id FROM issues w JOIN gitlab.note n ON n.issue_id = w.id
            UNION SELECT n.author_id FROM changes w JOIN gitlab.note n ON n.merge_request_id = w.id
            UNION SELECT a.user_id FROM changes w JOIN gitlab.approval a ON a.merge_request_id = w.id
            UNION SELECT a.user_id FROM issues w JOIN gitlab.issue_assignee a ON a.issue_id = w.id
                WHERE w.state = 'opened'
            UNION SELECT a.user_id FROM changes w JOIN gitlab.merge_request_assignee a ON a.merge_request_id = w.id
                WHERE w.state = 'opened'
            UNION SELECT r.user_id FROM changes w JOIN gitlab.reviewer r ON r.merge_request_id = w.id
                WHERE w.state = 'opened'
        )
        SELECT""" + StoredAccount.COLUMNS + """
        FROM actor JOIN public.provider_user u ON u.id = actor.id WHERE u.type IN ('USER', 'BOT')
        """, nativeQuery = true)
    List<StoredAccount> actors(long workspaceId, Long[] issues, Long[] changes);

    @Query(
            value =
                    "SELECT s.group_id FROM gitlab.workspace_group_settings s WHERE s.workspace_id = :workspaceId AND s.hidden",
            nativeQuery = true)
    Set<Long> hidden(long workspaceId);

    /** Returns 0 if the group is not in a group that the workspace connected. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = "WITH RECURSIVE" + " " + TREE + """
        INSERT INTO gitlab.workspace_group_settings (workspace_id, group_id, hidden)
        SELECT DISTINCT CAST(:workspaceId AS bigint), t.id, :hidden FROM tree t WHERE t.id = :groupId
        ON CONFLICT (workspace_id, group_id) DO UPDATE SET hidden = EXCLUDED.hidden
        """, nativeQuery = true)
    int hide(long workspaceId, long groupId, boolean hidden);
}
