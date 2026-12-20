package de.tum.cit.aet.hephaestus.workspaces.settings;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

@WorkspaceAgnostic("Every target operation carries its explicit workspace_id tenant boundary")
public interface ReviewScopeRepositoryRepository
        extends JpaRepository<ReviewScopeRepository, ReviewScopeRepository.Key> {
    List<ReviewScopeRepository> findByWorkspaceId(Long workspaceId);
}
