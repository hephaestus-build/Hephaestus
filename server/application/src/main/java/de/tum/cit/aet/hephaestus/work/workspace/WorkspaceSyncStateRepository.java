package de.tum.cit.aet.hephaestus.work.workspace;

import de.tum.cit.aet.hephaestus.connections.contract.RepositorySelection;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.spi.WorkspaceSyncStates.Times;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

/** The transaction must have bound the workspace, or row security hides the row and refuses each write. */
@Repository
public interface WorkspaceSyncStateRepository extends JpaRepository<WorkspaceSyncState, Long> {
    @WorkspaceAgnostic("An installation needs the exclusive owner before it can lock its workspace")
    @Query(value = "SELECT public.organization_workspace(:organizationId)", nativeQuery = true)
    Optional<Long> workspaceOf(long organizationId);

    record Link(long workspaceId, long organizationId) {}

    @WorkspaceAgnostic("A sync asks for the organization IDs of the given workspace and connection pairs")
    @Query(value = "SELECT * FROM public.workspace_organizations(:workspaceIds,:connectionIds)", nativeQuery = true)
    List<Link> linked(Long[] workspaceIds, Long[] connectionIds);

    @Modifying
    @Query(value = """
            INSERT INTO workspace_sync_state AS stored(workspace_id,connection_id,organization_id)
            VALUES (:workspaceId,:connectionId,:organizationId)
            ON CONFLICT (workspace_id,connection_id) DO UPDATE SET organization_id=excluded.organization_id
            WHERE stored.organization_id IS NULL OR stored.organization_id=excluded.organization_id
            """, nativeQuery = true)
    int link(long workspaceId, long connectionId, long organizationId);

    @Modifying
    @Query(
            "UPDATE WorkspaceSyncState s SET s.organizationId=NULL WHERE s.workspaceId=:workspaceId AND s.connectionId=:connectionId")
    void unlink(long workspaceId, long connectionId);

    // An unassigned choice still restricts discovery until this connection gets an explicit choice.
    @Query(value = """
            SELECT repository_selection FROM workspace_sync_state
            WHERE workspace_id=:workspaceId AND (connection_id=:connectionId OR connection_id IS NULL)
                AND repository_selection IS NOT NULL
            ORDER BY connection_id NULLS LAST LIMIT 1
            """, nativeQuery = true)
    Optional<RepositorySelection> findSelection(
            @Param("workspaceId") long workspaceId, @Param("connectionId") long connectionId);

    @Query(value = """
            SELECT s.organization_id, s.issue_types_synced_at, s.issue_dependencies_synced_at, s.sub_issues_synced_at
            FROM workspace_sync_state s JOIN workspace_source_provider src USING (workspace_id,connection_id)
            WHERE s.workspace_id = :workspaceId AND s.connection_id = :connectionId
            """, nativeQuery = true)
    Optional<Times> findTimes(@Param("workspaceId") long workspaceId, @Param("connectionId") long connectionId);

    @Modifying
    @Query(value = """
            INSERT INTO workspace_sync_state (workspace_id, connection_id, repository_selection) VALUES (:workspaceId, :connectionId, :selection)
            ON CONFLICT (workspace_id, connection_id) DO UPDATE SET repository_selection = EXCLUDED.repository_selection
            """, nativeQuery = true)
    void select(
            @Param("workspaceId") long workspaceId,
            @Param("connectionId") long connectionId,
            @Param("selection") String selection);

    /** Stores the given times. A null keeps the stored one. */
    @Modifying
    @Query(value = """
            INSERT INTO workspace_sync_state AS stored (
                workspace_id, connection_id, teams_synced_at, issue_types_synced_at, issue_dependencies_synced_at, sub_issues_synced_at)
            SELECT :workspaceId, src.connection_id, CAST(:teams AS timestamptz), CAST(:issueTypes AS timestamptz),
                CAST(:issueDependencies AS timestamptz), CAST(:subIssues AS timestamptz) FROM workspace_source_provider src
            WHERE src.workspace_id = :workspaceId AND src.connection_id = :connectionId
            ON CONFLICT (workspace_id, connection_id) DO UPDATE SET
                teams_synced_at = GREATEST(EXCLUDED.teams_synced_at, stored.teams_synced_at),
                issue_types_synced_at = GREATEST(EXCLUDED.issue_types_synced_at, stored.issue_types_synced_at),
                issue_dependencies_synced_at =
                    GREATEST(EXCLUDED.issue_dependencies_synced_at, stored.issue_dependencies_synced_at),
                sub_issues_synced_at = GREATEST(EXCLUDED.sub_issues_synced_at, stored.sub_issues_synced_at)
            """, nativeQuery = true)
    int recordSynced(
            @Param("workspaceId") long workspaceId,
            @Param("connectionId") long connectionId,
            @Param("teams") @Nullable Instant teams,
            @Param("issueTypes") @Nullable Instant issueTypes,
            @Param("issueDependencies") @Nullable Instant issueDependencies,
            @Param("subIssues") @Nullable Instant subIssues);

    /** The function answers for workspaces that this transaction did not bind, and only with yes or no. */
    @WorkspaceAgnostic("The erasure and the daily deletion keep a team while any workspace that has settings for it can"
            + " claim it")
    // The function checks all stored clocks. A predecessor can have the only row. Require a row for
    // the active source too, proved by its organization link, before the clock can release this team.
    @Query(value = """
            SELECT public.any_workspace_awaits_team_sync(:workspaceIds, :since) OR EXISTS (
                SELECT FROM unnest(CAST(:workspaceIds AS bigint[])) asked(id)
                WHERE NOT EXISTS (
                    SELECT FROM workspace_source_provider src
                    CROSS JOIN LATERAL public.workspace_organizations(ARRAY[src.workspace_id], ARRAY[src.connection_id]) link
                    JOIN organization org ON org.id = link.organization_id
                    WHERE src.workspace_id = asked.id AND src.provider_id = :providerId AND org.provider_id = :providerId
                      AND NOT EXISTS (SELECT FROM workspace_source_provider peer
                          WHERE peer.workspace_id = asked.id AND peer.connection_id <> src.connection_id)))
            """, nativeQuery = true)
    boolean anyAwaitsTeamSync(
            @Param("workspaceIds") Long[] workspaceIds,
            @Param("providerId") long providerId,
            @Param("since") Instant since);

    @Modifying
    @Query("DELETE FROM WorkspaceSyncState s WHERE s.workspaceId = :workspaceId")
    void deleteAllByWorkspaceId(@Param("workspaceId") long workspaceId);
}
