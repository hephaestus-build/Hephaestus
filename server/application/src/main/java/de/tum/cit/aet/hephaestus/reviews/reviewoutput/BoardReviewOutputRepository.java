package de.tum.cit.aet.hephaestus.reviews.reviewoutput;

import de.tum.cit.aet.hephaestus.reviews.model.Result;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** The results of a board review, each its own or reused. */
interface BoardReviewOutputRepository extends Repository<Result, UUID> {
    @Query(value = """
        SELECT s.* FROM review_item m
        JOIN result s ON s.id = m.result_id AND s.workspace_id = m.workspace_id
        WHERE m.workspace_id = :workspaceId AND m.review_id = :reviewId
        ORDER BY s.recorded_at DESC, s.id DESC LIMIT :limit
        """, nativeQuery = true)
    List<Result> findNewest(
            @Param("workspaceId") long workspaceId, @Param("reviewId") UUID reviewId, @Param("limit") int limit);
}
