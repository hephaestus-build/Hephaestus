package de.tum.cit.aet.hephaestus.mentor.plan;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import tools.jackson.databind.JsonNode;

/** Each call needs the workspace bound ({@code OwnerScope.ofWorkspaceJob}). Without it, the tables show no row. */
interface MentoringPlanVersionRepository extends JpaRepository<MentoringPlanVersion, MentoringPlanVersion.Id> {
    /** A version without its document. */
    record Published(int number, Instant publishedAt) {}

    record Visible(UUID planId, PlanAudience audience, JsonNode document) {}

    Optional<MentoringPlanVersion> findFirstByWorkspaceIdAndIdPlanIdOrderByIdNumberDesc(long workspaceId, UUID planId);

    Optional<MentoringPlanVersion> findByWorkspaceIdAndIdPlanIdAndIdNumber(long workspaceId, UUID planId, int number);

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.mentor.plan.MentoringPlanVersionRepository$Published(
            v.id.number, v.publishedAt)
        FROM MentoringPlanVersion v WHERE v.workspaceId = :workspaceId AND v.id.planId = :planId
        ORDER BY v.id.number DESC
        """)
    List<Published> findPublished(@Param("workspaceId") long workspaceId, @Param("planId") UUID planId);

    /** The plans of the workspace that were published at some time, also when they are withdrawn now. */
    @Query("SELECT DISTINCT v.id.planId FROM MentoringPlanVersion v WHERE v.workspaceId = :workspaceId")
    List<UUID> findPlansWithAVersion(@Param("workspaceId") long workspaceId);

    /** What the plans say that are published now. */
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.mentor.plan.MentoringPlanVersionRepository$Visible(
            p.id, p.audience, v.document)
        FROM MentoringPlan p JOIN MentoringPlanVersion v
            ON v.id.planId = p.id AND v.id.number = p.publishedVersion AND v.workspaceId = p.workspaceId
        WHERE p.workspaceId = :workspaceId
        """)
    List<Visible> findVisible(@Param("workspaceId") long workspaceId);
}
