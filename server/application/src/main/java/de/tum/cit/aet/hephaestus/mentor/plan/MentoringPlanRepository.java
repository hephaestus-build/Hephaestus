package de.tum.cit.aet.hephaestus.mentor.plan;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import tools.jackson.databind.JsonNode;

/** Each call needs the workspace bound ({@code OwnerScope.ofWorkspaceJob}). Without it, the tables show no row. */
interface MentoringPlanRepository extends JpaRepository<MentoringPlan, UUID> {
    record Summary(
            UUID id,
            PlanAudience audience,
            JsonNode draft,
            @Nullable JsonNode published,
            Instant updatedAt) {}

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.mentor.plan.MentoringPlanRepository$Summary(
            p.id, p.audience, p.draft, v.document, p.updatedAt)
        FROM MentoringPlan p LEFT JOIN MentoringPlanVersion v
          ON v.workspaceId = p.workspaceId AND v.id.planId = p.id AND v.id.number = p.publishedVersion
        WHERE p.workspaceId = :workspaceId
        ORDER BY p.updatedAt DESC, p.id
        """)
    List<Summary> summaries(@Param("workspaceId") long workspaceId);

    Optional<MentoringPlan> findByWorkspaceIdAndId(long workspaceId, UUID id);

    /** Holds the plan against every other change of it until the caller's transaction ends. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM MentoringPlan p WHERE p.workspaceId = :workspaceId AND p.id = :id")
    Optional<MentoringPlan> lock(@Param("workspaceId") long workspaceId, @Param("id") UUID id);

    boolean existsByWorkspaceIdAndId(long workspaceId, UUID id);

    long countByWorkspaceId(long workspaceId);
}
