package de.tum.cit.aet.hephaestus.project;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

public interface TeamDecisionRepository extends Repository<TeamDecision, UUID> {

    /**
     * The current record of each of the team's decision chains: the record that no other record of the team
     * supersedes. The newest decision comes first, then the lower id. Every reader of "current" reads it here.
     */
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.project.TeamDecisionRepository$Current(
          d.id, d.rootId, d.practiceId, d.problemIdentity, d.versionId, d.state, d.note, d.decidedAt)
        FROM TeamDecision d
        WHERE d.workspaceId = :workspaceId AND d.teamId = :teamId
          AND NOT EXISTS (
            SELECT 1 FROM TeamDecision s
            WHERE s.workspaceId = :workspaceId AND s.teamId = :teamId AND s.supersedesId = d.id)
        ORDER BY d.decidedAt DESC, d.id
        """)
    List<Current> findCurrentOfTeam(@Param("workspaceId") long workspaceId, @Param("teamId") UUID teamId);

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.project.TeamDecisionRepository$DecisionVersion(d.id, d.versionId)
        FROM TeamDecision d
        WHERE d.workspaceId = :workspaceId AND d.teamId = :teamId AND d.id IN :recordIds
        """)
    List<DecisionVersion> findVersions(
            @Param("workspaceId") long workspaceId,
            @Param("teamId") UUID teamId,
            @Param("recordIds") Collection<UUID> recordIds);

    record DecisionVersion(UUID decisionId, UUID versionId) {}

    /** The current record of one chain, without its author. */
    record Current(
            UUID id,
            UUID rootId,
            long practiceId,
            String problemIdentity,
            UUID versionId,
            TeamDecisionState state,
            @Nullable String note,
            Instant decidedAt) {}
}
