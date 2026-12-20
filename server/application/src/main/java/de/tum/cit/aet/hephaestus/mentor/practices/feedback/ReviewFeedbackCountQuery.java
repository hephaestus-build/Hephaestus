package de.tum.cit.aet.hephaestus.mentor.practices.feedback;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.practices.review.TeamContent;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.workspaces.practices.spi.FeedbackDestination;
import jakarta.persistence.EntityManager;
import jakarta.persistence.criteria.AbstractQuery;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * The feedback counts of the review pages, per state, in one read each. They are Criteria, because whether a review has
 * ended is a predicate that the reviews module adds ({@link TeamContent#endedReview}).
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ReviewFeedbackCountQuery {
    private final EntityManager entities;

    /** The available feedback of each review, per state. */
    List<StateCount> ofReviews(long workspaceId, Collection<UUID> reviewIds, TeamContent content) {
        var cb = entities.getCriteriaBuilder();
        var query = cb.createQuery(StateCount.class);
        var feedback = query.from(Feedback.class);
        var review = feedback.<UUID>get("reviewId");
        var state = feedback.<FeedbackState>get("state");
        query.select(cb.construct(StateCount.class, review, state, cb.count(feedback)))
                .where(
                        cb.equal(feedback.get("workspaceId"), workspaceId),
                        review.in(reviewIds),
                        available(query, cb, feedback, content))
                .groupBy(review, state);
        return entities.createQuery(query).getResultList();
    }

    /** The distinct available feedback that rests on each result, per state. */
    List<StateCount> ofResults(long workspaceId, Collection<UUID> resultIds, TeamContent content) {
        var cb = entities.getCriteriaBuilder();
        var query = cb.createQuery(StateCount.class);
        var feedback = query.from(Feedback.class);
        var basis = query.from(FeedbackBasis.class);
        var result = basis.<UUID>get("resultId");
        var state = feedback.<FeedbackState>get("state");
        query.select(cb.construct(StateCount.class, result, state, cb.countDistinct(feedback)))
                .where(
                        cb.equal(basis.get("feedbackId"), feedback.get("id")),
                        cb.equal(basis.get("workspaceId"), feedback.get("workspaceId")),
                        cb.equal(feedback.get("workspaceId"), workspaceId),
                        result.in(resultIds),
                        available(query, cb, feedback, content))
                .groupBy(result, state);
        return entities.createQuery(query).getResultList();
    }

    /** Feedback on the work or the practice page, unless it is from the review of an ended version or rests on one. */
    private static Predicate available(
            AbstractQuery<?> query, CriteriaBuilder cb, Root<Feedback> feedback, TeamContent content) {
        var ended = query.subquery(Integer.class);
        var basis = ended.from(FeedbackBasis.class);
        ended.select(cb.literal(1))
                .where(
                        cb.equal(basis.get("feedbackId"), feedback.get("id")),
                        cb.equal(basis.get("workspaceId"), feedback.get("workspaceId")),
                        content.endedResult(ended, cb, basis.get("resultId"), basis.get("workspaceId")));
        return cb.and(
                feedback.get("destination").in(FeedbackDestination.ON_WORK, FeedbackDestination.PRACTICE_PAGE),
                cb.not(content.endedReview(query, cb, feedback.get("reviewId"), feedback.get("workspaceId"))),
                cb.not(cb.exists(ended)));
    }

    /** How much feedback in one state a review or a result has. */
    record StateCount(UUID owner, FeedbackState state, long count) {}
}
