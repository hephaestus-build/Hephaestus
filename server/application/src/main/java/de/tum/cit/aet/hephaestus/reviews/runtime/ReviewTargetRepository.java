package de.tum.cit.aet.hephaestus.reviews.runtime;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface ReviewTargetRepository extends JpaRepository<ReviewTarget, UUID> {
    @Query("""
        select t.runId from ReviewTarget t where t.workspaceId=:workspaceId and t.reviewId=:reviewId and t.resultId=:resultId
        """)
    Optional<UUID> run(long workspaceId, UUID reviewId, UUID resultId);

    List<ReviewTarget> findByWorkspaceIdAndReviewIdOrderById(long workspaceId, UUID reviewId);
}
