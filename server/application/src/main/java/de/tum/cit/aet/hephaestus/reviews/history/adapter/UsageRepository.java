package de.tum.cit.aet.hephaestus.reviews.history.adapter;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.reviews.checks.BoardAudience;
import de.tum.cit.aet.hephaestus.reviews.history.contract.Reviews;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRepository;
import java.util.UUID;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

/** The totals of the public usage page. */
@Transactional(readOnly = true)
interface UsageRepository extends Repository<Review, UUID> {
    @WorkspaceAgnostic("Totals over every workspace of the organization, for the public usage page")
    @NativeQuery("""
            SELECT count(DISTINCT res.workspace_id) AS workspaces,
                   count(DISTINCT res.about_account_id) AS people,
                   count(DISTINCT res.item_id) AS work
            FROM review_check res
            JOIN review v ON v.id = res.review_id AND v.workspace_id = res.workspace_id
            WHERE v.""" + ReviewRepository.REVIEWED_WORK + " AND " + BoardAudience.REVIEW_V)
    Reviews.Usage count();
}
