package de.tum.cit.aet.hephaestus.practices.practice;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@WorkspaceAgnostic("Group reads and deletion carry workspaceId")
@Transactional(readOnly = true)
public interface PracticeGroupRepository extends JpaRepository<PracticeGroup, Long> {
    List<PracticeGroup> findByWorkspaceIdOrderByPositionAscNameAsc(Long workspaceId);

    List<PracticeGroup> findByWorkspaceIdAndShownToPeopleTrueOrderByPositionAscNameAsc(Long workspaceId);

    Optional<PracticeGroup> findByWorkspaceIdAndSlug(Long workspaceId, String slug);

    boolean existsByWorkspaceIdAndSlug(Long workspaceId, String slug);

    @Query("SELECT COALESCE(MAX(g.position), -1) FROM PracticeGroup g WHERE g.workspaceId = :workspaceId")
    int findMaxPosition(Long workspaceId);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query("DELETE FROM PracticeGroup g WHERE g.workspaceId = :workspaceId")
    void deleteAllByWorkspaceId(Long workspaceId);
}
