package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The group tree that one connection reads. */
@WorkspaceAgnostic("The caller proves the connection before reading its group tree")
@Transactional(readOnly = true)
public interface GroupRepository extends JpaRepository<Group, Long> {
    Optional<Group> findByConnectionIdAndServerIdAndNativeId(long connectionId, long serverId, long nativeId);

    /** Concurrent reads of the same group converge within one connection. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
            INSERT INTO gitlab."group" (workspace_id, connection_id, server_id, native_id, full_path, created_at)
            SELECT workspace_id, connection_id, server_id, :nativeId, :fullPath, CAST(:createdAt AS timestamptz)
            FROM active_connection WHERE kind='GITLAB' AND connection_id = :connectionId AND server_id = :serverId
            ON CONFLICT (connection_id, native_id) DO NOTHING
            """, nativeQuery = true)
    int insertIfAbsent(
            @Param("connectionId") long connectionId,
            @Param("serverId") long serverId,
            @Param("nativeId") long nativeId,
            @Param("fullPath") String fullPath,
            @Param("createdAt") @Nullable Instant createdAt);

    @WorkspaceAgnostic("Group sync names groups at or below the root of the connection that it proved")
    @Query(value = """
            WITH RECURSIVE below AS (
                SELECT g.id, g.native_id FROM gitlab."group" g
                WHERE g.parent_group_id = :rootId
                    AND NOT EXISTS (SELECT FROM gitlab.workspace_group held WHERE held.group_id = g.id)
                UNION
                SELECT g.id, g.native_id FROM gitlab."group" g JOIN below b ON g.parent_group_id = b.id
                WHERE NOT EXISTS (SELECT FROM gitlab.workspace_group held WHERE held.group_id = g.id))
            SELECT b.id FROM below b WHERE b.native_id <> ALL (CAST(:listed AS bigint[])) ORDER BY b.id
            """, nativeQuery = true)
    List<Long> findUnlistedBelow(@Param("rootId") long rootId, @Param("listed") Long[] listedNativeIds);

    /** Include groups read before the first link and groups whose parent GitLab no longer shows. */
    @Query(value = """
            SELECT id FROM gitlab."group"
            WHERE workspace_id = :workspaceId AND (CAST(:connectionId AS bigint) IS NULL OR connection_id = :connectionId)
            ORDER BY id
            """, nativeQuery = true)
    List<Long> forErasure(@Param("workspaceId") long workspaceId, @Param("connectionId") @Nullable Long connectionId);

    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("The erasure of a root group names only groups below it that no workspace holds")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(
            value = "UPDATE gitlab.project SET group_id = NULL WHERE group_id = ANY (CAST(:ids AS bigint[]))",
            nativeQuery = true)
    int releaseProjects(@Param("ids") Long[] ids);

    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("The erasure of a root group names only groups below it that no workspace holds")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(
            value =
                    "UPDATE gitlab.\"group\" SET parent_group_id = NULL WHERE parent_group_id = ANY (CAST(:ids AS bigint[]))",
            nativeQuery = true)
    int releaseSubgroups(@Param("ids") Long[] ids);

    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("The erasure of a root group names only groups below it that no workspace holds")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = "DELETE FROM gitlab.\"group\" WHERE id = ANY (CAST(:ids AS bigint[]))", nativeQuery = true)
    int deleteReleased(@Param("ids") Long[] ids);
}
