package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Which workspace holds a root group. */
@Transactional(readOnly = true)
public interface WorkspaceGroupRepository extends JpaRepository<WorkspaceGroup, Long> {
    Optional<WorkspaceGroup> findByWorkspaceIdAndConnectionId(long workspaceId, long connectionId);

    @WorkspaceAgnostic("Every workspace may read which workspace holds a group, so that a second claim is refused")
    Optional<WorkspaceGroup> findByGroupId(long groupId);

    @Query("SELECT link.groupId FROM WorkspaceGroup link WHERE link.workspaceId = :workspaceId")
    List<Long> linkedTo(@Param("workspaceId") long workspaceId);

    record Link(long workspaceId, long groupId) {}

    @WorkspaceAgnostic("A sync asks for the group ids of the given workspace and connection pairs")
    @NativeQuery("""
            SELECT link.workspace_id, link.group_id
            FROM unnest(CAST(:workspaceIds AS bigint[]), CAST(:connectionIds AS bigint[])) requested(workspace_id, connection_id)
            JOIN gitlab.workspace_group link USING (workspace_id, connection_id)
            """)
    List<Link> linked(@Param("workspaceIds") Long[] workspaceIds, @Param("connectionIds") Long[] connectionIds);

    /** Stores the link. It answers 0 for an organization of another tool, and while the connection has another group. */
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("Links one group, which the connection of the given workspace named, to that workspace")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @NativeQuery("""
            INSERT INTO gitlab.workspace_group AS stored (workspace_id, connection_id, group_id)
            SELECT :workspaceId, :connectionId, g.id FROM gitlab."group" g WHERE g.id = :groupId AND g.workspace_id = :workspaceId AND g.connection_id = :connectionId
            ON CONFLICT (workspace_id, connection_id) DO UPDATE SET group_id = excluded.group_id
            WHERE stored.group_id = excluded.group_id
            """)
    int link(
            @Param("workspaceId") long workspaceId,
            @Param("connectionId") long connectionId,
            @Param("groupId") long groupId);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(
            "DELETE FROM WorkspaceGroup link WHERE link.workspaceId = :workspaceId AND link.connectionId = :connectionId")
    void unlink(@Param("workspaceId") long workspaceId, @Param("connectionId") long connectionId);

    @Transactional(propagation = Propagation.MANDATORY)
    @NativeQuery("""
            WITH released AS (
                DELETE FROM gitlab.workspace_group WHERE workspace_id = :workspaceId
                  AND (CAST(:connectionId AS bigint) IS NULL OR connection_id = :connectionId)
                RETURNING group_id)
            SELECT group_id FROM released ORDER BY group_id
            """)
    List<Long> release(@Param("workspaceId") long workspaceId, @Param("connectionId") @Nullable Long connectionId);

    /**
     * Deletes what the workspace set for a group that lies neither at nor below a group that it holds. The erasure of
     * another tool's connection runs it too, so it does not clear the entities that the caller holds.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying(flushAutomatically = true)
    @Query(value = """
            WITH RECURSIVE reached AS (
                SELECT held.group_id AS id FROM gitlab.workspace_group held WHERE held.workspace_id = :workspaceId
                UNION
                SELECT g.id FROM gitlab."group" g JOIN reached r ON g.parent_group_id = r.id)
            DELETE FROM gitlab.workspace_group_settings s
            WHERE s.workspace_id = :workspaceId AND NOT EXISTS (SELECT FROM reached r WHERE r.id = s.group_id)
            """, nativeQuery = true)
    int deleteUnreachedSettings(@Param("workspaceId") long workspaceId);
}
