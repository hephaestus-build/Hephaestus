package de.tum.cit.aet.hephaestus.reviews.checks.reviewoutput;

import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/** The checks of a board review. */
@Transactional(readOnly = true)
public interface BoardReviewOutputRepository extends Repository<ReviewCheck, UUID> {
    @Query(value = """
        SELECT s.* FROM review_check s
        WHERE s.workspace_id = :workspaceId AND s.review_id = :reviewId
        ORDER BY s.recorded_at DESC, s.id DESC LIMIT :limit
        """, nativeQuery = true)
    List<ReviewCheck> findNewest(
            @Param("workspaceId") long workspaceId, @Param("reviewId") UUID reviewId, @Param("limit") int limit);

    Optional<ReviewCheck> findByWorkspaceIdAndReviewIdAndId(long workspaceId, UUID reviewId, UUID id);
}
