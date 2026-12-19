package de.tum.cit.aet.hephaestus.reviews.practices.review;

import de.tum.cit.aet.hephaestus.reviews.practices.model.Result;
import de.tum.cit.aet.hephaestus.reviews.practices.review.model.Review;
import de.tum.cit.aet.hephaestus.workspaces.practices.spi.ReviewAudience;
import jakarta.persistence.criteria.AbstractQuery;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Predicate;
import java.util.Collection;
import java.util.UUID;

/**
 * Whether a row of another module belongs to a {@code TEAM} review, as Criteria. The other module passes the ID that its
 * row holds and the row's workspace, so it names no entity and no table of reviews.
 */
final class TeamReviewCriteria {
    private TeamReviewCriteria() {}

    /** The review is a {@code TEAM} review and one of {@code among}. No review is one of an empty collection. */
    static Predicate reviewAmong(
            AbstractQuery<?> query,
            CriteriaBuilder cb,
            Expression<UUID> reviewId,
            Expression<Long> workspaceId,
            Collection<UUID> among) {
        if (among.isEmpty()) return cb.disjunction();
        var found = query.subquery(Integer.class);
        var review = found.from(Review.class);
        return cb.exists(found.select(cb.literal(1))
                .where(
                        cb.equal(review.get("id"), reviewId),
                        cb.equal(review.get("workspaceId"), workspaceId),
                        cb.equal(review.get("audience"), ReviewAudience.TEAM),
                        review.get("id").in(among)));
    }

    /** The result is from a {@code TEAM} review that is one of {@code among}, as {@link #reviewAmong}. */
    static Predicate resultAmong(
            AbstractQuery<?> query,
            CriteriaBuilder cb,
            Expression<UUID> resultId,
            Expression<Long> workspaceId,
            Collection<UUID> among) {
        if (among.isEmpty()) return cb.disjunction();
        var found = query.subquery(Integer.class);
        var result = found.from(Result.class);
        var review = found.from(Review.class);
        return cb.exists(found.select(cb.literal(1))
                .where(
                        cb.equal(result.get("id"), resultId),
                        cb.equal(result.get("workspaceId"), workspaceId),
                        cb.equal(review.get("id"), result.get("reviewId")),
                        cb.equal(review.get("workspaceId"), result.get("workspaceId")),
                        cb.equal(review.get("audience"), ReviewAudience.TEAM),
                        review.get("id").in(among)));
    }
}
