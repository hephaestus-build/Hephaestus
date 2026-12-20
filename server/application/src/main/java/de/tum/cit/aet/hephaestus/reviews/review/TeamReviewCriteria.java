package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import jakarta.persistence.criteria.AbstractQuery;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import java.util.Collection;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.modulith.NamedInterface;

/**
 * Whether a row of another module belongs to a {@code TEAM} review, as Criteria. The other module passes the ID that its
 * row holds and the row's workspace, so it names no entity and no table of reviews.
 */
@NamedInterface(name = "review", propagate = false)
public final class TeamReviewCriteria {
    private TeamReviewCriteria() {}

    /** The review is a {@code TEAM} review. */
    public static Predicate review(
            AbstractQuery<?> query, CriteriaBuilder cb, Expression<UUID> reviewId, Expression<Long> workspaceId) {
        return review(query, cb, reviewId, workspaceId, review -> cb.conjunction());
    }

    /** The review is a {@code TEAM} review and one of {@code among}. No review is one of an empty collection. */
    static Predicate reviewAmong(
            AbstractQuery<?> query,
            CriteriaBuilder cb,
            Expression<UUID> reviewId,
            Expression<Long> workspaceId,
            Collection<UUID> among) {
        if (among.isEmpty()) return cb.disjunction();
        return review(query, cb, reviewId, workspaceId, review -> review.in(among));
    }

    /** The result is from a {@code TEAM} review. */
    public static Predicate result(
            AbstractQuery<?> query, CriteriaBuilder cb, Expression<UUID> resultId, Expression<Long> workspaceId) {
        return result(query, cb, resultId, workspaceId, review -> cb.conjunction());
    }

    /** The result is from a {@code TEAM} review that is one of {@code among}, as {@link #reviewAmong}. */
    static Predicate resultAmong(
            AbstractQuery<?> query,
            CriteriaBuilder cb,
            Expression<UUID> resultId,
            Expression<Long> workspaceId,
            Collection<UUID> among) {
        if (among.isEmpty()) return cb.disjunction();
        return result(query, cb, resultId, workspaceId, review -> review.in(among));
    }

    private static Predicate review(
            AbstractQuery<?> query,
            CriteriaBuilder cb,
            Expression<UUID> reviewId,
            Expression<Long> workspaceId,
            Function<Path<UUID>, Predicate> which) {
        var found = query.subquery(Integer.class);
        var review = found.from(Review.class);
        return cb.exists(found.select(cb.literal(1))
                .where(
                        cb.equal(review.get("id"), reviewId),
                        cb.equal(review.get("workspaceId"), workspaceId),
                        cb.equal(review.get("audience"), ReviewAudience.TEAM),
                        which.apply(review.get("id"))));
    }

    private static Predicate result(
            AbstractQuery<?> query,
            CriteriaBuilder cb,
            Expression<UUID> resultId,
            Expression<Long> workspaceId,
            Function<Path<UUID>, Predicate> which) {
        var found = query.subquery(Integer.class);
        var result = found.from(Result.class);
        return cb.exists(found.select(cb.literal(1))
                .where(
                        cb.equal(result.get("id"), resultId),
                        cb.equal(result.get("workspaceId"), workspaceId),
                        review(found, cb, result.get("reviewId"), result.get("workspaceId"), which)));
    }
}
