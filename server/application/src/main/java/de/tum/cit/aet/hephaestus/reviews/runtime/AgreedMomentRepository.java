package de.tum.cit.aet.hephaestus.reviews.runtime;

import de.tum.cit.aet.hephaestus.reviews.review.AgreedMoment;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
interface AgreedMomentRepository extends Repository<AgreedMoment, UUID> {
    @Transactional
    AgreedMoment save(AgreedMoment moment);

    List<AgreedMoment> findByWorkspaceIdAndWorkflowId(long workspaceId, UUID workflowId);

    @Query("""
        SELECT DISTINCT m.workflowId FROM AgreedMoment m WHERE m.workspaceId=:workspaceId
        AND m.workflowId IS NOT NULL AND m.runId IS NULL AND (m.dueAt<=:now OR m.reachedBy IS NOT NULL)
        AND m.delivered=false AND EXISTS (SELECT 1 FROM ReviewRun r WHERE r.workspaceId=m.workspaceId
            AND r.runId=m.workflowId AND r.endedAt IS NULL)
        """)
    List<UUID> due(@Param("workspaceId") long workspaceId, @Param("now") Instant now);

    @Query("""
        SELECT MIN(m.dueAt) FROM AgreedMoment m WHERE m.workspaceId=:workspaceId
        AND (m.runId=:run OR (m.runId IS NULL AND :run IS NULL)) AND m.reachedBy IS NULL
        AND NOT EXISTS (SELECT 1 FROM ReviewSchedule s WHERE s.workspaceId=m.workspaceId AND s.moment=m AND s.enabled=false)
        AND NOT EXISTS (SELECT 1 FROM ReviewRun r WHERE r.workspaceId=m.workspaceId AND r.runId=m.workflowId AND r.endedAt IS NOT NULL)
        """)
    Optional<Instant> next(@Param("workspaceId") long workspaceId, @Param("run") @Nullable UUID run);
}
