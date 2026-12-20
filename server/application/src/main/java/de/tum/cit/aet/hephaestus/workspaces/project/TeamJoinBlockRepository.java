package de.tum.cit.aet.hephaestus.workspaces.project;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface TeamJoinBlockRepository extends JpaRepository<TeamJoinBlock, UUID> {

    /** Records an admin's removal of the person from the workspace. The database clock sets its time. */
    @Modifying
    @Query(value = """
        INSERT INTO team_join_block(id, workspace_id, account_id, team_id)
        VALUES (gen_random_uuid(), :workspaceId, :accountId, NULL)
        """, nativeQuery = true)
    void blockWorkspace(@Param("workspaceId") long workspaceId, @Param("accountId") long accountId);

    /** Records an admin's removal of the person from one team. The database clock sets its time. */
    @Modifying
    @Query(value = """
        INSERT INTO team_join_block(id, workspace_id, account_id, team_id)
        VALUES (gen_random_uuid(), :workspaceId, :accountId, :teamId)
        """, nativeQuery = true)
    void blockTeam(
            @Param("workspaceId") long workspaceId, @Param("accountId") long accountId, @Param("teamId") UUID teamId);

    /**
     * Whether an admin removed the person from the workspace, or from this team, at or after the team's link was made.
     * The caller holds the team and the link, which a team removal and a revoke take first, and the workspace, which a
     * workspace removal locks for update: a removal that commits before the caller's read is seen.
     */
    @Query(value = """
        SELECT EXISTS (
            SELECT 1 FROM team_join_block b
            JOIN project_team_join_link l ON l.workspace_id = b.workspace_id AND l.team_id = :teamId
            WHERE b.workspace_id = :workspaceId AND b.account_id = :accountId
              AND (b.team_id IS NULL OR b.team_id = :teamId)
              AND b.blocked_at >= l.created_at)
        """, nativeQuery = true)
    boolean blocksLink(
            @Param("workspaceId") long workspaceId, @Param("accountId") long accountId, @Param("teamId") UUID teamId);

    /** The blocks of one team, which its removal ends. A restore's replay calls it outside any transaction. */
    @Modifying
    @Transactional
    @Query(
            value = "DELETE FROM team_join_block WHERE workspace_id = :workspaceId AND team_id = :teamId",
            nativeQuery = true)
    void deleteOfTeam(@Param("workspaceId") long workspaceId, @Param("teamId") UUID teamId);

    /** A workspace purge keeps the workspace row, so its blocks do not go with it by the foreign key. */
    @Modifying
    @Query(value = "DELETE FROM team_join_block WHERE workspace_id = :workspaceId", nativeQuery = true)
    void deleteByWorkspaceId(@Param("workspaceId") long workspaceId);

    /** The claimed account keeps the removals of the unclaimed account that it absorbs. */
    @Modifying
    @WorkspaceAgnostic("Account absorption spans workspaces")
    @Query(value = "UPDATE team_join_block SET account_id = :target WHERE account_id = :source", nativeQuery = true)
    void absorbAccount(@Param("target") long target, @Param("source") long source);
}
