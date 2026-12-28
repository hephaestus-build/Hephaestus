package de.tum.cit.aet.hephaestus.work.scm.workspace.settings;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.Collection;
import java.util.Set;
import org.jspecify.annotations.Nullable;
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

    /**
     * A hidden team takes all its subteams with it. A secret team that the reader is not in takes the subteams that the
     * reader is not in. With no reader, no team is theirs.
     */
    @Query(value = """
        WITH RECURSIVE mine (id) AS (
            SELECT m.team_id FROM team_membership m WHERE m.user_id = CAST(:readerId AS bigint)
        ), excluded (id, hidden) AS (
            SELECT t.id, COALESCE(s.hidden, FALSE) FROM team t
            JOIN identity_provider p ON p.id = t.provider_id
            LEFT JOIN workspace_team_settings s ON s.team_id = t.id AND s.workspace_id = :workspaceId
            WHERE t.organization_id = :organizationId
              AND (s.hidden OR (:excludeSecret AND p.type IN (:secretTeamProviders) AND t.privacy = 'SECRET'
                  AND t.id NOT IN (SELECT id FROM mine)))
            UNION
            SELECT t.id, e.hidden FROM team t JOIN excluded e ON t.parent_id = e.id
            WHERE t.organization_id = :organizationId AND (e.hidden OR t.id NOT IN (SELECT id FROM mine))
        )
        SELECT DISTINCT id FROM excluded
        """, nativeQuery = true)
    Set<Long> findExcludedTeamIds(
            @Param("workspaceId") long workspaceId,
            @Param("organizationId") long organizationId,
            @Param("excludeSecret") boolean excludeSecret,
            @Param("secretTeamProviders") Collection<String> secretTeamProviders,
            @Param("readerId") @Nullable Long readerId);

    @Modifying
    @Transactional
    @Query("DELETE FROM WorkspaceTeamSettings wts WHERE wts.id.workspaceId = :workspaceId")
    void deleteAllByWorkspaceId(@Param("workspaceId") Long workspaceId);
}
