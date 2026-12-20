package de.tum.cit.aet.hephaestus.workspaces.project;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface ProjectTeamRepository extends JpaRepository<ProjectTeam, UUID> {

    /** A team that is not removed. */
    record Standing(UUID id, String name) {}

    /** The team that a create call's request key names, removed or not. */
    record Requested(UUID id, String name, boolean removed) {}

    /** A team row that the caller's transaction holds. */
    interface Held {
        String getName();

        boolean getRemoved();
    }

    @Query(value = """
        SELECT new de.tum.cit.aet.hephaestus.workspaces.project.ProjectTeamRepository$Standing(t.id, t.name)
        FROM ProjectTeam t WHERE t.workspaceId = :workspaceId AND t.removedAt IS NULL
        ORDER BY t.name, t.id
        """, countQuery = """
        SELECT COUNT(t) FROM ProjectTeam t WHERE t.workspaceId = :workspaceId AND t.removedAt IS NULL
        """)
    Page<Standing> findStanding(@Param("workspaceId") long workspaceId, Pageable pageable);

    /** The name of a team that is not removed, without a lock. */
    @Query("""
        SELECT t.name FROM ProjectTeam t
        WHERE t.workspaceId = :workspaceId AND t.id = :teamId AND t.removedAt IS NULL
        """)
    Optional<String> findStandingName(@Param("workspaceId") long workspaceId, @Param("teamId") UUID teamId);

    /**
     * Inserts the team unless the workspace has one with the request key. It waits for an unfinished insert of the same
     * key.
     */
    @Modifying
    @Query(value = """
        INSERT INTO project_team(id, workspace_id, name, created_at, request_key)
        VALUES (:id, :workspaceId, :name, clock_timestamp(), :requestKey)
        ON CONFLICT (workspace_id, request_key) WHERE request_key IS NOT NULL DO NOTHING
        """, nativeQuery = true)
    int insertIfAbsent(
            @Param("id") UUID id,
            @Param("workspaceId") long workspaceId,
            @Param("name") String name,
            @Param("requestKey") UUID requestKey);

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.workspaces.project.ProjectTeamRepository$Requested(
            t.id, t.name, CASE WHEN t.removedAt IS NULL THEN false ELSE true END)
        FROM ProjectTeam t WHERE t.workspaceId = :workspaceId AND t.requestKey = :requestKey
        """)
    Optional<Requested> findByRequestKey(@Param("workspaceId") long workspaceId, @Param("requestKey") UUID requestKey);

    /**
     * Holds the team against every other change of it until the caller's transaction ends. A writer of the team's work
     * holds its key only, so it can still add a row that names the team.
     */
    @Query(
            value = "SELECT name AS \"name\", removed_at IS NOT NULL AS \"removed\" FROM project_team"
                    + " WHERE id = :teamId AND workspace_id = :workspaceId FOR NO KEY UPDATE",
            nativeQuery = true)
    Optional<Held> lockForChange(@Param("workspaceId") long workspaceId, @Param("teamId") UUID teamId);

    /**
     * Holds the team for a join through its link, against its key too. An admin's removal from the team takes the key
     * before it locks the member row, so it waits for a join that started first and then finds the row that the join
     * added. A writer of the team's work waits only while the join runs.
     */
    @Query(
            value = "SELECT name AS \"name\", removed_at IS NOT NULL AS \"removed\" FROM project_team"
                    + " WHERE id = :teamId AND workspace_id = :workspaceId FOR UPDATE",
            nativeQuery = true)
    Optional<Held> lockForJoin(@Param("workspaceId") long workspaceId, @Param("teamId") UUID teamId);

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
