package de.tum.cit.aet.hephaestus.work.integrations.gitlab.group;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** The groups of one GitLab server. A caller proves its connection before it asks. */
@WorkspaceAgnostic("Groups are shared by the workspaces of one GitLab server; a caller proves its connection first")
public interface GroupRepository extends JpaRepository<Group, Long> {
    Optional<Group> findByProviderIdAndNativeId(long providerId, long nativeId);

    List<Group> findAllByProviderIdAndNativeIdIn(long providerId, Collection<Long> nativeIds);

    /**
     * The stored groups below the root that a complete list of its groups did not name. A group that a workspace
     * holds, and everything below it, is left out: the list of that group decides there.
     */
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

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(
            value = "UPDATE gitlab.project SET group_id = NULL WHERE group_id = ANY (CAST(:ids AS bigint[]))",
            nativeQuery = true)
    int releaseProjects(@Param("ids") Long[] ids);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(
            value =
                    "UPDATE gitlab.\"group\" SET parent_group_id = NULL WHERE parent_group_id = ANY (CAST(:ids AS bigint[]))",
            nativeQuery = true)
    int releaseSubgroups(@Param("ids") Long[] ids);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = "DELETE FROM gitlab.\"group\" WHERE id = ANY (CAST(:ids AS bigint[]))", nativeQuery = true)
    int deleteReleased(@Param("ids") Long[] ids);
}
