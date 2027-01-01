package de.tum.cit.aet.hephaestus.context.queries.activity;

import java.util.Set;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@Transactional(readOnly = true)
public interface ActivityAutomationRepository extends JpaRepository<ActivityAutomation, ActivityAutomation.Id> {
    @Query("SELECT a.id.userId FROM ActivityAutomation a WHERE a.id.workspaceId = :workspaceId")
    Set<Long> findUserIds(@Param("workspaceId") long workspaceId);

    @Transactional(propagation = Propagation.MANDATORY)
    void deleteAllById_WorkspaceId(Long workspaceId);
}
