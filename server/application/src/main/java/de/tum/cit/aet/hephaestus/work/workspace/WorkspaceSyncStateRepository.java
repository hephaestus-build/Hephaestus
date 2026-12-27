package de.tum.cit.aet.hephaestus.work.workspace;

import de.tum.cit.aet.hephaestus.connections.connection.RepositorySelection;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.spi.WorkspaceSyncStates.Times;
import java.time.Instant;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

/** The transaction must have bound the workspace, or row security hides the row and refuses each write. */
@Repository
interface WorkspaceSyncStateRepository extends JpaRepository<WorkspaceSyncState, Long> {
    @Query("SELECT s.repositorySelection FROM WorkspaceSyncState s WHERE s.workspaceId = :workspaceId")
    Optional<RepositorySelection> findSelection(@Param("workspaceId") long workspaceId);

    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.work.spi.WorkspaceSyncStates$Times(
                s.issueTypesSyncedAt, s.issueDependenciesSyncedAt, s.subIssuesSyncedAt)
            FROM WorkspaceSyncState s WHERE s.workspaceId = :workspaceId
            """)
    Optional<Times> findTimes(@Param("workspaceId") long workspaceId);

    @Modifying
    @Query(value = """
            INSERT INTO workspace_sync_state (workspace_id, repository_selection) VALUES (:workspaceId, :selection)
            ON CONFLICT (workspace_id) DO UPDATE SET repository_selection = EXCLUDED.repository_selection
            """, nativeQuery = true)
    void select(@Param("workspaceId") long workspaceId, @Param("selection") String selection);

    /** Stores the given times. A null keeps the stored one. */
    @Modifying
    @Query(value = """
            INSERT INTO workspace_sync_state AS stored (
                workspace_id, teams_synced_at, issue_types_synced_at, issue_dependencies_synced_at, sub_issues_synced_at)
            VALUES (:workspaceId, CAST(:teams AS timestamptz), CAST(:issueTypes AS timestamptz),
                CAST(:issueDependencies AS timestamptz), CAST(:subIssues AS timestamptz))
            ON CONFLICT (workspace_id) DO UPDATE SET
                teams_synced_at = COALESCE(EXCLUDED.teams_synced_at, stored.teams_synced_at),
                issue_types_synced_at = COALESCE(EXCLUDED.issue_types_synced_at, stored.issue_types_synced_at),
                issue_dependencies_synced_at =
                    COALESCE(EXCLUDED.issue_dependencies_synced_at, stored.issue_dependencies_synced_at),
                sub_issues_synced_at = COALESCE(EXCLUDED.sub_issues_synced_at, stored.sub_issues_synced_at)
            """, nativeQuery = true)
    void recordSynced(
            @Param("workspaceId") long workspaceId,
            @Param("teams") @Nullable Instant teams,
            @Param("issueTypes") @Nullable Instant issueTypes,
            @Param("issueDependencies") @Nullable Instant issueDependencies,
            @Param("subIssues") @Nullable Instant subIssues);

    /** The function answers for workspaces that this transaction did not bind, and only with yes or no. */
    @WorkspaceAgnostic("The erasure and the daily deletion keep a team while any workspace that has settings for it can"
            + " claim it")
    @Query(value = "SELECT public.any_workspace_awaits_team_sync(:workspaceIds, :since)", nativeQuery = true)
    boolean anyAwaitsTeamSync(@Param("workspaceIds") Long[] workspaceIds, @Param("since") Instant since);

    @Modifying
    @Query("DELETE FROM WorkspaceSyncState s WHERE s.workspaceId = :workspaceId")
    void deleteAllByWorkspaceId(@Param("workspaceId") long workspaceId);
}
