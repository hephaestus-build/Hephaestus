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
     * reader is not in. An owner of the organization sees its secret teams, as in the tool. With no reader, and for a
     * reader whose role in the organization the tool did not say, only their own teams are theirs.
     */
    @Query(value = """
        WITH RECURSIVE mine (id) AS (
            SELECT m.team_id FROM team_membership m
            JOIN team owned ON owned.id = m.team_id AND owned.organization_id = :organizationId
            JOIN "user" u ON u.id = m.user_id AND u.provider_id = owned.provider_id AND u.type = 'USER'
            JOIN standing_link_view link ON link.provider_id = u.provider_id AND link.provider_team_id = ''
                AND link.provider_user_key = CAST(u.native_id AS text)
            JOIN member_view reader ON reader.workspace_id = :workspaceId AND reader.account_id = link.account_id
                AND reader.is_current
            WHERE reader.account_id = CAST(:readerAccountId AS bigint)
        ), owner AS (
            SELECT 1 FROM organization_membership o
            JOIN "user" u ON u.id = o.user_id AND u.type = 'USER'
            JOIN standing_link_view link ON link.provider_id = u.provider_id AND link.provider_team_id = ''
                AND link.provider_user_key = CAST(u.native_id AS text)
            JOIN member_view reader ON reader.workspace_id = :workspaceId AND reader.account_id = link.account_id
                AND reader.is_current
            WHERE o.organization_id = :organizationId AND o.native_role = 'ADMIN'
              AND (o.expires_at IS NULL OR o.expires_at > now())
              AND reader.account_id = CAST(:readerAccountId AS bigint)
        ), excluded (id, hidden) AS (
            SELECT t.id, :excludeHidden AND COALESCE(s.hidden, FALSE) FROM team t
            JOIN identity_provider p ON p.id = t.provider_id
            LEFT JOIN workspace_team_settings s ON s.team_id = t.id AND s.workspace_id = :workspaceId
            WHERE t.organization_id = :organizationId
              AND ((:excludeHidden AND s.hidden) OR (:excludeSecret AND p.type IN (:secretTeamProviders) AND t.privacy = 'SECRET'
                  AND NOT EXISTS (SELECT 1 FROM owner) AND t.id NOT IN (SELECT id FROM mine)))
            UNION
            SELECT t.id, e.hidden FROM team t JOIN excluded e ON t.parent_id = e.id
            WHERE t.organization_id = :organizationId AND (e.hidden OR t.id NOT IN (SELECT id FROM mine))
        )
        SELECT DISTINCT id FROM excluded
        """, nativeQuery = true)
    Set<Long> findExcludedTeamIds(
            @Param("workspaceId") long workspaceId,
            @Param("organizationId") long organizationId,
            @Param("excludeHidden") boolean excludeHidden,
            @Param("excludeSecret") boolean excludeSecret,
            @Param("secretTeamProviders") Collection<String> secretTeamProviders,
            @Param("readerAccountId") @Nullable Long readerAccountId);

    @Modifying
    @Transactional
    @Query("DELETE FROM WorkspaceTeamSettings wts WHERE wts.id.workspaceId = :workspaceId")
    void deleteAllByWorkspaceId(@Param("workspaceId") Long workspaceId);
}
