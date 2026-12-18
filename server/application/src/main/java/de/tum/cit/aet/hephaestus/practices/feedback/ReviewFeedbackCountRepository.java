package de.tum.cit.aet.hephaestus.practices.feedback;

import de.tum.cit.aet.hephaestus.practices.review.TeamAudience;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackState;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** The feedback counts of the review pages, per state, in one read each. */
interface ReviewFeedbackCountRepository extends Repository<Feedback, UUID> {
    /** The feedback counts of each review on the page, per state, in one read. */
    @Query(
            value = "SELECT f.review_id AS reviewId,f.state,count(*) AS count FROM feedback f WHERE"
                    + " f.workspace_id=:ws AND f.review_id IN (:ids)"
                    + " AND " + TeamAudience.FEEDBACK_AVAILABLE
                    + " GROUP BY f.review_id,f.state",
            nativeQuery = true)
    List<ReviewStateCount> reviewCounts(long ws, Collection<UUID> ids, String endedReviews);

    @Query(value = """
        SELECT b.result_id AS resultId, f.state, COUNT(DISTINCT f.id) AS count
        FROM feedback f JOIN feedback_basis b ON b.feedback_id = f.id AND b.workspace_id = f.workspace_id
        WHERE f.workspace_id = :workspaceId AND b.result_id IN (:ids) AND\s""" + TeamAudience.FEEDBACK_AVAILABLE + """
        GROUP BY b.result_id, f.state
        """, nativeQuery = true)
    List<ResultStateCount> resultCounts(long workspaceId, Collection<UUID> ids, String endedReviews);

    interface StateCount {
        FeedbackState getState();

        long getCount();
    }

    interface ReviewStateCount extends StateCount {
        UUID getReviewId();
    }

    interface ResultStateCount extends StateCount {
        UUID getResultId();
    }
}
