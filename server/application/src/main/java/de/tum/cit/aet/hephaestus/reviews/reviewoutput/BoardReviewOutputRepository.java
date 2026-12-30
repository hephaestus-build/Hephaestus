package de.tum.cit.aet.hephaestus.reviews.reviewoutput;

import de.tum.cit.aet.hephaestus.reviews.model.Result;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** The results of a board review. */
interface BoardReviewOutputRepository extends Repository<Result, UUID> {
    @Query(value = """
        SELECT s.* FROM result s
        WHERE s.workspace_id = :workspaceId AND s.review_id = :reviewId
        ORDER BY s.recorded_at DESC, s.id DESC LIMIT :limit
        """, nativeQuery = true)
    List<Result> findNewest(
            @Param("workspaceId") long workspaceId, @Param("reviewId") UUID reviewId, @Param("limit") int limit);

    Optional<Result> findByWorkspaceIdAndReviewIdAndId(long workspaceId, UUID reviewId, UUID id);
}
