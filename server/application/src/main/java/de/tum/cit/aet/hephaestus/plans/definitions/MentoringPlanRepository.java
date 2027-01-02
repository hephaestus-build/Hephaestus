package de.tum.cit.aet.hephaestus.plans.definitions;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/** Each call needs the workspace bound ({@code OwnerScope.ofWorkspaceJob}). Without it, the tables show no row. */
@Transactional(readOnly = true)
public interface MentoringPlanRepository extends JpaRepository<MentoringPlan, UUID> {
    List<MentoringPlan> findByWorkspaceIdOrderByUpdatedAtDescIdAsc(long workspaceId);

    Optional<MentoringPlan> findByWorkspaceIdAndId(long workspaceId, UUID id);

    /** Holds the plan against every other change of it until the caller's transaction ends. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM MentoringPlan p WHERE p.workspaceId = :workspaceId AND p.id = :id")
    Optional<MentoringPlan> lock(@Param("workspaceId") long workspaceId, @Param("id") UUID id);

    boolean existsByWorkspaceIdAndId(long workspaceId, UUID id);

    long countByWorkspaceId(long workspaceId);
}
