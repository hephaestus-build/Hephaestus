package de.tum.cit.aet.hephaestus.project;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface ProjectTeamRepository extends JpaRepository<ProjectTeam, UUID> {

    /** Removes the team, unless it is removed already. The database removes its items and withdraws their versions. */
    @Modifying
    @Transactional
    @Query(
            value = "UPDATE project_team SET removed_at = now()"
                    + " WHERE id = :teamId AND workspace_id = :workspaceId AND removed_at IS NULL",
            nativeQuery = true)
    void removeIfStanding(@Param("workspaceId") long workspaceId, @Param("teamId") UUID teamId);

    boolean existsByIdAndWorkspaceIdAndRemovedAtIsNull(UUID id, long workspaceId);

    /** The database deletes each team's members with it. */
    @Modifying
    @Query("DELETE FROM ProjectTeam t WHERE t.workspaceId = :workspaceId")
    void deleteByWorkspaceId(@Param("workspaceId") long workspaceId);
}
