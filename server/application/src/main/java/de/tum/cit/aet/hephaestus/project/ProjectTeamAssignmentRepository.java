package de.tum.cit.aet.hephaestus.project;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

@ConditionalOnServerRole
interface ProjectTeamAssignmentRepository extends Repository<ProjectTeamAssignment, UUID> {

    record Match(UUID id, UUID teamId, @Nullable Instant appliedAt) {}

    @Transactional(readOnly = true)
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.project.ProjectTeamAssignmentRepository$Match(a.id, a.teamId, a.appliedAt)
        FROM ProjectTeamAssignment a
        WHERE a.workspaceId = :workspaceId AND a.providerRegistrationId = :provider AND a.identifier = :identifier
        """)
    Optional<Match> findByKey(
            @Param("workspaceId") long workspaceId,
            @Param("provider") String provider,
            @Param("identifier") String identifier);
}
