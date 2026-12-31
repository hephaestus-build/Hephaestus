package de.tum.cit.aet.hephaestus.work.activity;

import java.util.Set;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface ActivityAutomationRepository extends JpaRepository<ActivityAutomation, ActivityAutomation.Id> {
    @Query("SELECT a.id.userId FROM ActivityAutomation a WHERE a.id.workspaceId = :workspaceId")
    Set<Long> findUserIds(@Param("workspaceId") long workspaceId);

    void deleteAllById_WorkspaceId(Long workspaceId);
}
