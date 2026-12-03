package de.tum.cit.aet.hephaestus.project;

import de.tum.cit.aet.hephaestus.core.WorkspaceAgnostic;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface ProjectTeamJoinLinkRepository extends JpaRepository<ProjectTeamJoinLink, UUID> {

    record Link(String token, Instant createdAt, @Nullable Instant expiresAt) {}

    /** The team's link, also one that expired: staff read it until they revoke it. */
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.project.ProjectTeamJoinLinkRepository$Link(
            l.token, l.createdAt, l.expiresAt)
        FROM ProjectTeamJoinLink l WHERE l.workspaceId = :workspaceId AND l.teamId = :teamId
        """)
    Optional<Link> findOfTeam(@Param("workspaceId") long workspaceId, @Param("teamId") UUID teamId);

    /** The team whose link this token is, in this workspace, while the link has not expired. */
    @Query(value = """
        SELECT team_id FROM project_team_join_link
        WHERE workspace_id = :workspaceId AND token = :token AND (expires_at IS NULL OR expires_at > clock_timestamp())
        """, nativeQuery = true)
    Optional<UUID> findTeamOfToken(@Param("workspaceId") long workspaceId, @Param("token") String token);

    /**
     * The team's link while it is still this token and has not expired. The caller holds the team, which a revoke also
     * takes first.
     */
    @Query(value = """
        SELECT team_id FROM project_team_join_link
        WHERE workspace_id = :workspaceId AND team_id = :teamId AND token = :token
          AND (expires_at IS NULL OR expires_at > clock_timestamp())
        FOR SHARE
        """, nativeQuery = true)
    Optional<UUID> holdLink(
            @Param("workspaceId") long workspaceId, @Param("teamId") UUID teamId, @Param("token") String token);

    /** Makes the team's link unless it has one. The caller holds the team, so no other link appears meanwhile. */
    @Modifying
    @Query(value = """
        INSERT INTO project_team_join_link(team_id, workspace_id, token, created_at, expires_at)
        VALUES (:teamId, :workspaceId, :token, clock_timestamp(), CAST(:expiresAt AS timestamptz))
        ON CONFLICT (team_id) DO NOTHING
        """, nativeQuery = true)
    int insertIfAbsent(
            @Param("workspaceId") long workspaceId,
            @Param("teamId") UUID teamId,
            @Param("token") String token,
            @Param("expiresAt") @Nullable Instant expiresAt);

    @Modifying
    @Query(
            value = "DELETE FROM project_team_join_link WHERE workspace_id = :workspaceId AND team_id = :teamId",
            nativeQuery = true)
    int deleteOfTeam(@Param("workspaceId") long workspaceId, @Param("teamId") UUID teamId);

    /** A recovery start: a restore must not bring back a link that staff revoked after the restore point. */
    @WorkspaceAgnostic("A recovery start ends every join link of every workspace")
    @Modifying
    @Transactional
    @Query(value = "DELETE FROM project_team_join_link", nativeQuery = true)
    int deleteAllLinks();
}
