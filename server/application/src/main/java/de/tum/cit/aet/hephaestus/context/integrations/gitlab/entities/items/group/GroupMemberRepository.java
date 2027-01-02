package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The members of the groups of one GitLab server. A caller proves its connection before it asks. */
@WorkspaceAgnostic("Members are shared by the workspaces of one GitLab server; a caller proves its connection first")
@Transactional(readOnly = true)
public interface GroupMemberRepository extends JpaRepository<GroupMember, GroupMember.Id> {

    /** Stores one way a person has into the group. The database leaves out an erased person. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
            INSERT INTO gitlab.group_member (group_id, user_id, origin, access_level, from_group_native_id, expires_at)
            VALUES (:groupId, :userId, :origin, :accessLevel, :fromGroupNativeId, CAST(:expiresAt AS timestamptz))
            ON CONFLICT (group_id, user_id, origin) DO UPDATE
            SET access_level = EXCLUDED.access_level, from_group_native_id = EXCLUDED.from_group_native_id,
                expires_at = EXCLUDED.expires_at
            """, nativeQuery = true)
    void store(
            @Param("groupId") long groupId,
            @Param("userId") long userId,
            @Param("origin") String origin,
            @Param("accessLevel") @Nullable String accessLevel,
            @Param("fromGroupNativeId") @Nullable Long fromGroupNativeId,
            @Param("expiresAt") @Nullable Instant expiresAt);

    /**
     * Removes every member of the group that a complete list did not name, in one statement. The database then ends
     * what these people had through the group once, not once for each row.
     *
     * @param kept one text for each listed row: the user's id, a colon, the origin
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("Group sync names groups at or below the root of the connection that it proved")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            DELETE FROM gitlab.group_member m
            WHERE m.group_id = :groupId AND (m.user_id || ':' || m.origin) <> ALL (CAST(:kept AS text[]))
            """, nativeQuery = true)
    int deleteUnlisted(@Param("groupId") long groupId, @Param("kept") String[] kept);

    /** Removes one person from the group, in every way the group gave. */
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("Group sync names groups at or below the root of the connection that it proved")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(
            value = "DELETE FROM gitlab.group_member m WHERE m.group_id = :groupId AND m.user_id = :userId",
            nativeQuery = true)
    int deleteMember(@Param("groupId") long groupId, @Param("userId") long userId);

    /** Removes the ways into the group that GitLab no longer names for one person. */
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("Group sync names groups at or below the root of the connection that it proved")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            DELETE FROM gitlab.group_member m
            WHERE m.group_id = :groupId AND m.user_id = :userId AND m.origin <> ALL (CAST(:kept AS text[]))
            """, nativeQuery = true)
    int deleteOtherOrigins(
            @Param("groupId") long groupId, @Param("userId") long userId, @Param("kept") String[] keptOrigins);

    /** Who has Maintainer or more in the group. */
    @WorkspaceAgnostic("Group sync names groups at or below the root of the connection that it proved")
    @Query(value = """
            SELECT DISTINCT m.user_id FROM gitlab.group_member m
            WHERE m.group_id = :groupId AND m.access_level IN ('MAINTAINER', 'OWNER', 'ADMIN')
            """, nativeQuery = true)
    Set<Long> findAdministrators(@Param("groupId") long groupId);

    /** Removes every member of these groups in one statement. */
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("The erasure of a root group names only groups below it that no workspace holds")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = "DELETE FROM gitlab.group_member WHERE group_id = ANY (CAST(:ids AS bigint[]))", nativeQuery = true)
    int deleteAllOf(@Param("ids") Long[] groupIds);
}
