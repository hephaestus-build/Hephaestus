package de.tum.cit.aet.hephaestus.reviews.privacy.adapter;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.reviews.review.BoardReviews;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/** The board reviews that one account asked for. */
@Transactional(readOnly = true)
interface BoardReviewExportRepository extends Repository<Review, UUID> {

    record Asked(long workspaceId, UUID reviewId) {}

    @WorkspaceAgnostic("The self-service export reads the board reviews that the account asked for in every workspace")
    @Query(
            value = "SELECT v.workspace_id, v.id FROM review v WHERE v.requested_by_id = :accountId AND "
                    + BoardReviews.REVIEW_V + " ORDER BY v.created_at, v.id",
            nativeQuery = true)
    List<Asked> findAsked(@Param("accountId") long accountId);
}
