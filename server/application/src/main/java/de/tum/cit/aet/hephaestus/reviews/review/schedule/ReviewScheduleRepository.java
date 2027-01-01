package de.tum.cit.aet.hephaestus.reviews.review.schedule;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
public interface ReviewScheduleRepository extends JpaRepository<ReviewSchedule, UUID> {
    @EntityGraph(attributePaths = "moment")
    Optional<ReviewSchedule> findByIdAndWorkspaceId(UUID id, long workspaceId);

    @EntityGraph(attributePaths = "moment")
    List<ReviewSchedule> findByWorkspaceIdOrderByKindAsc(long workspaceId);

    boolean existsByWorkspaceIdAndKind(long workspaceId, String kind);

    @WorkspaceAgnostic("The scheduler reads due schedules across workspaces")
    @Query(
            "SELECT s FROM ReviewSchedule s WHERE s.enabled = TRUE AND s.moment.dueAt <= :now ORDER BY s.moment.dueAt, s.id")
    List<ReviewSchedule> findDue(@Param("now") Instant now, Pageable pageable);
}
