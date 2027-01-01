package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The members of the projects of one GitLab server. A caller proves its connection before it asks. */
@WorkspaceAgnostic("Members are shared by the workspaces of one GitLab server; a caller proves its connection first")
@Transactional(readOnly = true)
public interface ProjectMemberRepository extends JpaRepository<ProjectMember, ProjectMember.Id> {

    /** Stores one way a person has into the project. The database leaves out an erased person. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
            INSERT INTO gitlab.project_member (project_id, user_id, origin, access_level, from_group_native_id, expires_at)
            VALUES (:projectId, :userId, :origin, :accessLevel, :fromGroupNativeId, CAST(:expiresAt AS timestamptz))
            ON CONFLICT (project_id, user_id, origin) DO UPDATE
            SET access_level = EXCLUDED.access_level, from_group_native_id = EXCLUDED.from_group_native_id,
                expires_at = EXCLUDED.expires_at
            """, nativeQuery = true)
    void store(
            @Param("projectId") long projectId,
            @Param("userId") long userId,
            @Param("origin") String origin,
            @Param("accessLevel") @Nullable String accessLevel,
            @Param("fromGroupNativeId") @Nullable Long fromGroupNativeId,
            @Param("expiresAt") @Nullable Instant expiresAt);

    /**
     * Removes every member of the project that a complete list did not name, in one statement.
     *
     * @param kept one text for each listed row: the user's id, a colon, the origin
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic(
            "A sync or event of one project, whose connection it proved, names the project or one of its rows")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            DELETE FROM gitlab.project_member m
            WHERE m.project_id = :projectId AND (m.user_id || ':' || m.origin) <> ALL (CAST(:kept AS text[]))
            """, nativeQuery = true)
    int deleteUnlisted(@Param("projectId") long projectId, @Param("kept") String[] kept);

    /** Removes one person from the project, in every way that gave the access. */
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic(
            "A sync or event of one project, whose connection it proved, names the project or one of its rows")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(
            value = "DELETE FROM gitlab.project_member m WHERE m.project_id = :projectId AND m.user_id = :userId",
            nativeQuery = true)
    int deleteMember(@Param("projectId") long projectId, @Param("userId") long userId);

    /** Removes one person from every project below the group where no list has said yet what gave the access. */
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("Group sync names groups at or below the root of the connection that it proved")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            WITH RECURSIVE tree AS (
                SELECT CAST(:rootId AS bigint) AS id
                UNION
                SELECT g.id FROM gitlab."group" g JOIN tree t ON g.parent_group_id = t.id)
            DELETE FROM gitlab.project_member m USING gitlab.project p, tree t
            WHERE p.group_id = t.id AND m.project_id = p.id AND m.user_id = :userId AND m.origin = 'UNKNOWN'
            """, nativeQuery = true)
    int deleteUnexplainedBelow(@Param("rootId") long rootId, @Param("userId") long userId);
}
