package de.tum.cit.aet.hephaestus.work.integrations.github.organization;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The installation can resolve an organization before binding a workspace. Only its workspace can change it. */
@Transactional(readOnly = true)
interface WorkspaceOrganizationRepository extends Repository<WorkspaceOrganization, Long> {
    @WorkspaceAgnostic("An installation needs the exclusive owner before it can lock its workspace")
    @Query(
            value = "SELECT workspace_id FROM github.workspace_organization WHERE organization_id = :organizationId",
            nativeQuery = true)
    Optional<Long> workspaceOf(long organizationId);

    @Query(
            value = "SELECT organization_id FROM github.workspace_organization WHERE workspace_id = :workspaceId",
            nativeQuery = true)
    List<Long> linkedTo(long workspaceId);

    record Link(long workspaceId, long organizationId) {}

    @WorkspaceAgnostic("A sync asks for the organization IDs of the given workspace and connection pairs")
    @Query(value = """
        SELECT link.workspace_id, link.organization_id
        FROM unnest(CAST(:workspaceIds AS bigint[]), CAST(:connectionIds AS bigint[])) requested(workspace_id, connection_id)
        JOIN github.workspace_organization link USING (workspace_id, connection_id)
        """, nativeQuery = true)
    List<Link> linked(Long[] workspaceIds, Long[] connectionIds);

    /** Changes nothing for an organization that GitHub does not have. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        INSERT INTO github.workspace_organization AS stored(workspace_id,connection_id,organization_id)
        SELECT :workspaceId,:connectionId,o.id FROM github.organization o WHERE o.id=:organizationId
        ON CONFLICT (workspace_id,connection_id) DO UPDATE SET organization_id=excluded.organization_id
        WHERE stored.organization_id=excluded.organization_id
        """, nativeQuery = true)
    int link(long workspaceId, long connectionId, long organizationId);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        DELETE FROM github.workspace_organization WHERE workspace_id = :workspaceId AND connection_id = :connectionId
        """, nativeQuery = true)
    void unlink(long workspaceId, long connectionId);

    @Transactional(propagation = Propagation.MANDATORY)
    @Query(value = """
        WITH released AS (
            DELETE FROM github.workspace_organization WHERE workspace_id = :workspaceId
              AND (CAST(:connectionId AS bigint) IS NULL OR connection_id = :connectionId)
            RETURNING organization_id
        )
        SELECT organization_id FROM released ORDER BY organization_id
        """, nativeQuery = true)
    List<Long> release(long workspaceId, @Nullable Long connectionId);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query("DELETE FROM WorkspaceOrganization link WHERE link.workspaceId = :workspaceId")
    void deleteAllByWorkspaceId(long workspaceId);
}
