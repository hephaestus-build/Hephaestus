package de.tum.cit.aet.hephaestus.work.integration.submission;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * A team project's work end, and the expiry dates of that project's versions that it shortens. Every query names the
 * team and its workspace: a sibling project's versions and rows stay as they are.
 */
public interface TeamProjectWorkEndRepository extends Repository<TeamProjectWorkEnd, TeamProjectWorkEnd.Key> {

    @Query("SELECT e.endsOn FROM TeamProjectWorkEnd e WHERE e.workspaceId = :workspaceId AND e.teamId = :teamId")
    Optional<LocalDate> findEnd(@Param("workspaceId") long workspaceId, @Param("teamId") UUID teamId);

    /**
     * Sets the end of a team project of the workspace. The same end again leaves the row as it is. The caller has
     * checked, through the project module, that the team stands in the workspace.
     */
    @Modifying
    @NativeQuery("""
            INSERT INTO team_project_work_end(workspace_id, team_id, ends_on, updated_at)
            VALUES (:workspaceId, :teamId, :endsOn, clock_timestamp())
            ON CONFLICT (workspace_id, team_id)
            DO UPDATE SET ends_on = EXCLUDED.ends_on, updated_at = EXCLUDED.updated_at
             WHERE team_project_work_end.ends_on IS DISTINCT FROM EXCLUDED.ends_on
            """)
    int save(@Param("workspaceId") long workspaceId, @Param("teamId") UUID teamId, @Param("endsOn") LocalDate endsOn);

    @Modifying
    @Query("DELETE FROM TeamProjectWorkEnd e WHERE e.workspaceId = :workspaceId AND e.teamId = :teamId")
    int delete(@Param("workspaceId") long workspaceId, @Param("teamId") UUID teamId);

    @Modifying
    @Query("DELETE FROM TeamProjectWorkEnd e WHERE e.workspaceId = :workspaceId")
    int deleteOfWorkspace(@Param("workspaceId") long workspaceId);

    /** How many of the team's versions that members can still read a keep-until would end earlier than now planned. */
    @Query("""
            SELECT COUNT(v) FROM TeamItemVersion v
              JOIN TeamItem i ON i.id = v.itemId AND i.workspaceId = v.workspaceId
             WHERE v.workspaceId = :workspaceId AND i.teamId = :teamId
               AND v.state = de.tum.cit.aet.hephaestus.work.integration.submission.TeamVersionState.AVAILABLE
               AND v.expiresAt > :keepUntil AND v.expiresAt > CURRENT_TIMESTAMP
            """)
    long countShortened(
            @Param("workspaceId") long workspaceId,
            @Param("teamId") UUID teamId,
            @Param("keepUntil") Instant keepUntil);

    /** The earliest end of a version of the team that members can still read. */
    @Query("""
            SELECT MIN(v.expiresAt) FROM TeamItemVersion v
              JOIN TeamItem i ON i.id = v.itemId AND i.workspaceId = v.workspaceId
             WHERE v.workspaceId = :workspaceId AND i.teamId = :teamId
               AND v.state = de.tum.cit.aet.hephaestus.work.integration.submission.TeamVersionState.AVAILABLE
               AND v.expiresAt > CURRENT_TIMESTAMP
            """)
    @Nullable
    Instant findEarliestExpiry(@Param("workspaceId") long workspaceId, @Param("teamId") UUID teamId);

    /**
     * Moves every available version of the team that would end later than the keep-until to it. It locks them in id
     * order, as a change of the workspace's end, an erasure and a team or item removal do. A stored end only ever moves
     * earlier, and a version of another team stays as it is.
     */
    @Modifying
    @NativeQuery("""
            UPDATE team_item_version v SET expires_at = :keepUntil
             WHERE v.workspace_id = :workspaceId AND v.state = 'AVAILABLE' AND v.expires_at > :keepUntil
               AND v.id IN (SELECT l.id FROM team_item_version l
                              JOIN team_item i ON i.id = l.item_id AND i.workspace_id = l.workspace_id
                             WHERE l.workspace_id = :workspaceId AND i.team_id = :teamId
                               AND l.state = 'AVAILABLE' AND l.expires_at > :keepUntil
                             ORDER BY l.id FOR NO KEY UPDATE OF l)
            """)
    int shorten(
            @Param("workspaceId") long workspaceId,
            @Param("teamId") UUID teamId,
            @Param("keepUntil") Instant keepUntil);
}
