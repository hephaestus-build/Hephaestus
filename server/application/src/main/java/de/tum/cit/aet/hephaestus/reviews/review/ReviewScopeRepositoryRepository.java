package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

@WorkspaceAgnostic("Every target operation carries its explicit workspace_id tenant boundary")
public interface ReviewScopeRepositoryRepository
        extends JpaRepository<ReviewScopeRepository, ReviewScopeRepository.Key> {
    List<ReviewScopeRepository> findByWorkspaceId(Long workspaceId);

    @Modifying
    @Query("DELETE FROM ReviewScopeRepository s WHERE s.workspaceId = :workspaceId AND s.itemId = :itemId")
    void forget(long workspaceId, long itemId);
}
