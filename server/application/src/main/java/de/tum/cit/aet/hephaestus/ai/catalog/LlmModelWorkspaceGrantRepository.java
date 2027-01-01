package de.tum.cit.aet.hephaestus.ai.catalog;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The grant allowlist: which workspaces may use a {@code GRANTED}-visibility instance model.
 *
 * <p>The bypass is declared per method rather than on the interface: a repository-wide one would also
 * have excused the bind-time check, the one read here that must stay pinned to a single workspace.
 */
@Transactional(readOnly = true)
public interface LlmModelWorkspaceGrantRepository
        extends JpaRepository<LlmModelWorkspaceGrant, LlmModelWorkspaceGrant.Id> {
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM LlmModelWorkspaceGrant g WHERE g.id.workspaceId = :workspaceId")
    int deleteAllByWorkspaceId(@Param("workspaceId") Long workspaceId);

    @WorkspaceAgnostic("Instance-admin sharing editor lists all workspaces a catalog model is granted to")
    List<LlmModelWorkspaceGrant> findByIdModelId(Long modelId);

    @WorkspaceAgnostic("Instance-admin catalog list resolves grants for many models across all workspaces")
    List<LlmModelWorkspaceGrant> findByIdModelIdIn(Collection<Long> modelIds);

    boolean existsByIdModelIdAndIdWorkspaceId(Long modelId, Long workspaceId);
}
