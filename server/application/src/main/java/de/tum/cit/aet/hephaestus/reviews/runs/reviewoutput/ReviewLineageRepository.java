package de.tum.cit.aet.hephaestus.reviews.runs.reviewoutput;

import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
interface ReviewLineageRepository extends Repository<ReviewCheck, UUID> {

    @Query(value = """
        SELECT r.id FROM review_check r WHERE r.workspace_id = :workspaceId AND r.review_id = :reviewId
        ORDER BY r.recorded_at DESC, r.id DESC LIMIT :limit
        """, nativeQuery = true)
    List<UUID> findChecksOfReview(
            @Param("workspaceId") long workspaceId, @Param("reviewId") UUID reviewId, @Param("limit") int limit);
}
