package de.tum.cit.aet.hephaestus.work.scm.workspace.settings;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.Collection;
import java.util.Set;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
@WorkspaceAgnostic("Queried by explicit workspace ID - settings queries always workspace-scoped")
public interface WorkspaceTeamSettingsRepository
        extends JpaRepository<WorkspaceTeamSettings, WorkspaceTeamSettings.Id> {
    @Query("""
        SELECT wts.team.id FROM WorkspaceTeamSettings wts
        WHERE wts.id.workspaceId = :workspaceId AND wts.hidden = true
        """)
    Set<Long> findHiddenTeamIdsByWorkspace(@Param("workspaceId") Long workspaceId);

    @Query(value = """
        WITH RECURSIVE excluded (id) AS (
            SELECT t.id FROM team t
            JOIN identity_provider p ON p.id = t.provider_id
            LEFT JOIN workspace_team_settings s ON s.team_id = t.id AND s.workspace_id = :workspaceId
            WHERE t.organization_id = :organizationId
              AND (s.hidden OR (:excludeSecret AND p.type IN (:secretTeamProviders) AND t.privacy = 'SECRET'))
            UNION
            SELECT t.id FROM team t JOIN excluded e ON t.parent_id = e.id
            WHERE t.organization_id = :organizationId
        )
        SELECT id FROM excluded
        """, nativeQuery = true)
    Set<Long> findExcludedTeamIds(
            @Param("workspaceId") long workspaceId,
            @Param("organizationId") long organizationId,
            @Param("excludeSecret") boolean excludeSecret,
            @Param("secretTeamProviders") Collection<String> secretTeamProviders);

    @Modifying
    @Transactional
    @Query("DELETE FROM WorkspaceTeamSettings wts WHERE wts.id.workspaceId = :workspaceId")
    void deleteAllByWorkspaceId(@Param("workspaceId") Long workspaceId);
}
