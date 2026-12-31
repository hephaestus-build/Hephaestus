package de.tum.cit.aet.hephaestus.work.integrations.gitlab.group;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.List;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** Whom a connected group makes a member of the workspace. {@link GroupWorkspaceMembers} is the only reader. */
@WorkspaceAgnostic(
        "Groups are shared by the workspaces of one GitLab server; the caller holds the connection of the root")
interface GroupRosterQueries extends Repository<Group, Long> {

    /**
     * One person.
     *
     * @param admin        whether the connected group itself gives Maintainer or more
     * @param levelUnknown whether the person is in the connected group with a level that no read has stored yet
     */
    record Entry(long userId, boolean admin, boolean levelUnknown) {}

    /**
     * Everyone in the connected group, at any level and by any way; everyone whom a group below it holds itself or
     * through an invitation; and everyone whose highest level in a project of these groups is Reporter or Developer,
     * such as a student. A project's invited groups do not count. A group below that a workspace holds for itself is
     * left out with everything under it.
     */
    @Query(value = """
            WITH RECURSIVE tree AS (
                SELECT CAST(:rootId AS bigint) AS id
                UNION
                SELECT g.id FROM gitlab."group" g JOIN tree t ON g.parent_group_id = t.id
                WHERE NOT EXISTS (SELECT FROM gitlab.workspace_group held WHERE held.group_id = g.id)),
            in_project AS (
                SELECT m.user_id, max(CASE m.access_level WHEN 'NO_ACCESS' THEN 0 WHEN 'MINIMAL_ACCESS' THEN 5
                    WHEN 'GUEST' THEN 10 WHEN 'PLANNER' THEN 15 WHEN 'REPORTER' THEN 20 WHEN 'DEVELOPER' THEN 30
                    WHEN 'MAINTAINER' THEN 40 WHEN 'OWNER' THEN 50 ELSE 100 END) AS highest
                FROM tree t JOIN gitlab.project p ON p.group_id = t.id JOIN gitlab.project_member m ON m.project_id = p.id
                WHERE m.origin <> 'INVITED' AND m.access_level IS NOT NULL
                GROUP BY m.project_id, m.user_id),
            granted AS (
                SELECT m.user_id, coalesce(m.access_level IN ('MAINTAINER', 'OWNER', 'ADMIN'), false) AS admin,
                    m.access_level IS NULL AS level_unknown
                FROM gitlab.group_member m WHERE m.group_id = :rootId
                UNION ALL
                SELECT m.user_id, false, false FROM tree t JOIN gitlab.group_member m ON m.group_id = t.id
                WHERE t.id <> :rootId AND m.origin <> 'INHERITED'
                    AND coalesce(m.access_level, '') NOT IN ('NO_ACCESS', 'MINIMAL_ACCESS')
                UNION ALL
                SELECT i.user_id, false, false FROM in_project i JOIN public."user" u ON u.id = i.user_id
                WHERE i.highest IN (20, 30)
                    AND NOT public.person_identity_erased(u.provider_id, CAST(u.native_id AS text), ''))
            SELECT user_id, bool_or(admin) AS admin, bool_or(level_unknown) AS level_unknown
            FROM granted GROUP BY user_id
            """, nativeQuery = true)
    List<Entry> roster(@Param("rootId") long rootId);

    /** Whether a project below the root still holds a member whose level no read has stored. */
    @Query(value = """
            WITH RECURSIVE tree AS (
                SELECT CAST(:rootId AS bigint) AS id
                UNION
                SELECT g.id FROM gitlab."group" g JOIN tree t ON g.parent_group_id = t.id
                WHERE NOT EXISTS (SELECT FROM gitlab.workspace_group held WHERE held.group_id = g.id))
            SELECT EXISTS (SELECT FROM tree t JOIN gitlab.project p ON p.group_id = t.id
                JOIN gitlab.project_member m ON m.project_id = p.id WHERE m.access_level IS NULL)
            """, nativeQuery = true)
    boolean anyProjectLevelUnknown(@Param("rootId") long rootId);
}
