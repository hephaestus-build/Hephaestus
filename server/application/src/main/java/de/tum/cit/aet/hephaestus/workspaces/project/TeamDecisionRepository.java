package de.tum.cit.aet.hephaestus.workspaces.project;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

public interface TeamDecisionRepository extends Repository<TeamDecision, UUID> {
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
}
