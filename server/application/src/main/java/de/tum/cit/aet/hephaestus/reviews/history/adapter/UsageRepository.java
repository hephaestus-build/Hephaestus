package de.tum.cit.aet.hephaestus.reviews.history.adapter;

import de.tum.cit.aet.hephaestus.reviews.checks.BoardAudience;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRepository;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/** What one workspace adds to the totals of the public usage page. */
@Transactional(readOnly = true)
interface UsageRepository extends Repository<Review, UUID> {
    String COUNTED = """
            FROM review_check res
            JOIN review v ON v.id = res.review_id AND v.workspace_id = res.workspace_id
            WHERE res.workspace_id = :workspaceId AND v.""" + ReviewRepository.REVIEWED_WORK + " AND " + BoardAudience.REVIEW_V;

    @NativeQuery("SELECT DISTINCT res.about_account_id " + COUNTED + " AND res.about_account_id IS NOT NULL")
    List<Long> people(@Param("workspaceId") long workspaceId);

    @NativeQuery("SELECT count(DISTINCT res.item_id) " + COUNTED)
    long work(@Param("workspaceId") long workspaceId);
}
