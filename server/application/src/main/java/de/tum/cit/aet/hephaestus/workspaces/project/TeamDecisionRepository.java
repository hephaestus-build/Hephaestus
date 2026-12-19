package de.tum.cit.aet.hephaestus.workspaces.project;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

public interface TeamDecisionRepository extends Repository<TeamDecision, UUID> {

    /**
     * The current record of each of the team's decision chains: the record that no other record of the team
     * supersedes. The newest decision comes first, then the lower id. Every reader of "current" reads it here.
     */
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.workspaces.project.TeamDecisionRepository$Current(
          d.id, d.rootId, d.practiceId, d.problemIdentity, d.versionId, d.state, d.note, d.decidedAt, d.decidedBy)
        FROM TeamDecision d
        WHERE d.workspaceId = :workspaceId AND d.teamId = :teamId
          AND NOT EXISTS (
            SELECT 1 FROM TeamDecision s
            WHERE s.workspaceId = :workspaceId AND s.teamId = :teamId AND s.supersedesId = d.id)
        ORDER BY d.decidedAt DESC, d.id
        """)
    List<Current> findCurrentOfTeam(@Param("workspaceId") long workspaceId, @Param("teamId") UUID teamId);

    /** Whether the team has a record with this id in the chain of {@code rootId}, current or superseded. */
    boolean existsByIdAndRootIdAndWorkspaceIdAndTeamId(UUID id, UUID rootId, long workspaceId, UUID teamId);

    /**
     * Serializes the decision writes of one team until the caller's transaction ends, so that a writer reads the team's
     * current records and appends to them before the next one reads them. It takes no row lock.
     */
    @Query(value = """
        SELECT count(pg_advisory_xact_lock(hashtextextended('team-decision:' || CAST(t.id AS text), 0)))
        FROM project_team t WHERE t.id = :teamId AND t.workspace_id = :workspaceId
        """, nativeQuery = true)
    long holdTeamWrites(@Param("workspaceId") long workspaceId, @Param("teamId") UUID teamId);

    /**
     * Appends a record. The database clock dates it, and the insert trigger checks the author, the version, the
     * practice and the chain again.
     */
    @Modifying
    @Query(value = """
        INSERT INTO team_decision(id, workspace_id, team_id, root_id, supersedes_id, version_id, practice_id,
          problem_identity, state, note, decided_by, decided_at)
        VALUES (:#{#d.id()}, :#{#d.workspaceId()}, :#{#d.teamId()}, :#{#d.rootId()},
          CAST(:#{#d.supersedesId()} AS uuid), :#{#d.versionId()}, :#{#d.practiceId()}, :#{#d.problemIdentity()},
          :#{#d.state()}, CAST(:#{#d.note()} AS text), :#{#d.decidedBy()}, clock_timestamp())
        """, nativeQuery = true)
    int append(@Param("d") NewDecision d);

    /** One record to append; {@code supersedesId} is null for the first record of a chain. */
    record NewDecision(
            UUID id,
            long workspaceId,
            UUID teamId,
            UUID rootId,
            @Nullable UUID supersedesId,
            UUID versionId,
            long practiceId,
            String problemIdentity,
            String state,
            @Nullable String note,
            long decidedBy) {}

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.workspaces.project.TeamDecisionRepository$DecisionVersion(d.id, d.versionId)
        FROM TeamDecision d
        WHERE d.workspaceId = :workspaceId AND d.teamId = :teamId AND d.id IN :recordIds
        """)
    List<DecisionVersion> findVersions(
            @Param("workspaceId") long workspaceId,
            @Param("teamId") UUID teamId,
            @Param("recordIds") Collection<UUID> recordIds);

    record DecisionVersion(UUID decisionId, UUID versionId) {}

    /**
     * The current record of one chain. {@code decidedBy} is null once an erasure removed the author; the port for other
     * modules leaves it out.
     */
    record Current(
            UUID id,
            UUID rootId,
            long practiceId,
            String problemIdentity,
            UUID versionId,
            TeamDecisionState state,
            @Nullable String note,
            Instant decidedAt,
            @Nullable Long decidedBy) {}
}
