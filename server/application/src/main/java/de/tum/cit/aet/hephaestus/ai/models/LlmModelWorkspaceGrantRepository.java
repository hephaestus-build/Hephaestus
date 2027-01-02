package de.tum.cit.aet.hephaestus.ai.models;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The grant allowlist: which workspaces may use a {@code GRANTED}-visibility instance model. */
@Transactional(readOnly = true)
public interface LlmModelWorkspaceGrantRepository
        extends JpaRepository<LlmModelWorkspaceGrant, LlmModelWorkspaceGrant.Id> {
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM LlmModelWorkspaceGrant g WHERE g.id.workspaceId = :workspaceId")
    int deleteAllByWorkspaceId(@Param("workspaceId") Long workspaceId);

    List<LlmModelWorkspaceGrant> findByIdWorkspaceIdAndIdModelIdIn(Long workspaceId, Collection<Long> modelIds);

    @WorkspaceAgnostic("Names the workspaces of the organization that an instance step then visits one by one")
    @Query(value = "SELECT * FROM public.workspaces_with_models()", nativeQuery = true)
    List<Long> findWorkspacesWithModels();

    boolean existsByIdModelIdAndIdWorkspaceId(Long modelId, Long workspaceId);
}
