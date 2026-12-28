package de.tum.cit.aet.hephaestus.work.scm.workspace.settings;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.List;
import java.util.Set;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
@WorkspaceAgnostic("Queried by explicit workspace ID - settings queries always workspace-scoped")
public interface WorkspaceTeamRepositorySettingsRepository
        extends JpaRepository<WorkspaceTeamRepositorySettings, WorkspaceTeamRepositorySettings.Id> {
    @Query("""
        SELECT wtrs.repository.id FROM WorkspaceTeamRepositorySettings wtrs
        WHERE wtrs.id.workspaceId = :workspaceId AND wtrs.hiddenFromContributions = true
        """)
    Set<Long> findHiddenRepositoryIdsByWorkspace(@Param("workspaceId") Long workspaceId);

    @Query("""
        SELECT s.id FROM WorkspaceTeamRepositorySettings s
        WHERE s.id.workspaceId = :workspaceId AND s.id.teamId IN :teamIds AND s.hiddenFromContributions = true
        """)
    List<WorkspaceTeamRepositorySettings.Id> findHiddenRepositoriesByWorkspaceAndTeams(
            @Param("workspaceId") long workspaceId, @Param("teamIds") Set<Long> teamIds);

    @Modifying
    @Transactional
    @Query("DELETE FROM WorkspaceTeamRepositorySettings wtrs WHERE wtrs.id.workspaceId = :workspaceId")
    void deleteAllByWorkspaceId(@Param("workspaceId") Long workspaceId);
}
