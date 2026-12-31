package de.tum.cit.aet.hephaestus.work.integrations.gitlab.group;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** The groups of one GitLab server. A caller proves its connection before it asks. */
@WorkspaceAgnostic("Groups are shared by the workspaces of one GitLab server; a caller proves its connection first")
public interface GroupRepository extends JpaRepository<Group, Long> {
    Optional<Group> findByProviderIdAndNativeId(long providerId, long nativeId);

    List<Group> findAllByProviderIdAndNativeIdIn(long providerId, Collection<Long> nativeIds);

    /** Makes the row of a group. Two workspaces can read one group at the same time, and the second keeps the first row. */
    @Modifying
    @Query(value = """
            INSERT INTO gitlab."group" (provider_id, native_id, full_path, created_at)
            VALUES (:providerId, :nativeId, :fullPath, CAST(:createdAt AS timestamptz))
            ON CONFLICT (provider_id, native_id) DO NOTHING
            """, nativeQuery = true)
    int insertIfAbsent(
            @Param("providerId") long providerId,
            @Param("nativeId") long nativeId,
            @Param("fullPath") String fullPath,
            @Param("createdAt") @Nullable Instant createdAt);

    /**
     * Holds the removal of groups until the transaction ends. Two workspaces that let a group and its subgroup go at the
     * same time each still see the other's hold, and neither deletes the subgroup. So each takes this lock before it reads
     * who holds what, and the second one reads after the first committed.
     */
    @Query(
            value = "SELECT count(pg_advisory_xact_lock(hashtextextended('gitlab.group-removal', 0)))",
            nativeQuery = true)
    long lockForRemoval();

    /**
     * The stored groups below the root that a complete list of its groups did not name. A group that a workspace
     * holds, and everything below it, is left out: the list of that group decides there.
     */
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

    /**
     * Takes the groups that the list did not name out of the tree, where a workspace holds them or a group above them.
     * What lies below such a group stays with it.
     */
    @WorkspaceAgnostic("Group sync names groups at or below the root of the connection that it proved")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            WITH RECURSIVE below AS (
                SELECT g.id, g.native_id, false AS parent_unlisted,
                    EXISTS (SELECT FROM gitlab.workspace_group held WHERE held.group_id = g.id) AS held
                FROM gitlab."group" g WHERE g.parent_group_id = :rootId
                UNION
                SELECT g.id, g.native_id, b.native_id <> ALL (CAST(:listed AS bigint[])),
                    b.held OR EXISTS (SELECT FROM gitlab.workspace_group held WHERE held.group_id = g.id)
                FROM gitlab."group" g JOIN below b ON g.parent_group_id = b.id)
            UPDATE gitlab."group" g SET parent_group_id = NULL FROM below b
            WHERE g.id = b.id AND b.held AND b.native_id <> ALL (CAST(:listed AS bigint[]))
                AND NOT b.parent_unlisted
            """, nativeQuery = true)
    int detachUnlistedHeldBelow(@Param("rootId") long rootId, @Param("listed") Long[] listedNativeIds);

    /**
     * The released roots and every group below them, without a group that a workspace holds and what lies below it. A
     * root below a held group is left out too: the list of the held group decides about its row.
     */
    @WorkspaceAgnostic("The erasure of a root group names only groups below it that no workspace holds")
    @Query(value = """
            WITH RECURSIVE above AS (
                SELECT g.id AS root_id, g.parent_group_id AS id FROM gitlab."group" g
                WHERE g.id = ANY (CAST(:rootIds AS bigint[]))
                UNION
                SELECT a.root_id, g.parent_group_id FROM above a JOIN gitlab."group" g ON g.id = a.id
            ), below AS (
                SELECT g.id FROM gitlab."group" g
                WHERE g.id = ANY (CAST(:rootIds AS bigint[]))
                    AND NOT EXISTS (SELECT FROM gitlab.workspace_group held WHERE held.group_id = g.id)
                    AND NOT EXISTS (SELECT FROM above a JOIN gitlab.workspace_group held ON held.group_id = a.id
                        WHERE a.root_id = g.id)
                UNION
                SELECT g.id FROM gitlab."group" g JOIN below b ON g.parent_group_id = b.id
                WHERE NOT EXISTS (SELECT FROM gitlab.workspace_group held WHERE held.group_id = g.id))
            SELECT b.id FROM below b ORDER BY b.id
            """, nativeQuery = true)
    List<Long> findUnheldFrom(@Param("rootIds") Long[] rootIds);

    @WorkspaceAgnostic("The erasure of a root group names only groups below it that no workspace holds")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(
            value = "UPDATE gitlab.project SET group_id = NULL WHERE group_id = ANY (CAST(:ids AS bigint[]))",
            nativeQuery = true)
    int releaseProjects(@Param("ids") Long[] ids);

    @WorkspaceAgnostic("The erasure of a root group names only groups below it that no workspace holds")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(
            value =
                    "UPDATE gitlab.\"group\" SET parent_group_id = NULL WHERE parent_group_id = ANY (CAST(:ids AS bigint[]))",
            nativeQuery = true)
    int releaseSubgroups(@Param("ids") Long[] ids);

    @WorkspaceAgnostic("The erasure of a root group names only groups below it that no workspace holds")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = "DELETE FROM gitlab.\"group\" WHERE id = ANY (CAST(:ids AS bigint[]))", nativeQuery = true)
    int deleteReleased(@Param("ids") Long[] ids);
}
