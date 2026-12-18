package de.tum.cit.aet.hephaestus.practices.feedback;

import de.tum.cit.aet.hephaestus.practices.model.Result;
import de.tum.cit.aet.hephaestus.practices.review.TeamAudience;
import de.tum.cit.aet.hephaestus.practices.review.model.Review;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewAudience;
import java.util.Objects;
import org.springframework.data.jpa.domain.Specification;

/** {@link TeamAudience#FEEDBACK} as Criteria, for the feedback reads that the mentor builds as a {@link Specification}. */
public final class TeamFeedbackAudience {
    private TeamFeedbackAudience() {}

    public static Specification<Feedback> feedbackShown() {
        return (feedback, criteria, cb) -> {
            var query = Objects.requireNonNull(criteria);
            var own = query.subquery(Integer.class);
            var review = own.from(Review.class);
            own.select(cb.literal(1))
                    .where(
                            cb.equal(review.get("id"), feedback.get("reviewId")),
                            cb.equal(review.get("workspaceId"), feedback.get("workspaceId")),
                            cb.equal(review.get("audience"), ReviewAudience.TEAM));
            var basis = query.subquery(Integer.class);
            var edge = basis.from(FeedbackBasis.class);
            var result = basis.from(Result.class);
            var source = basis.from(Review.class);
            basis.select(cb.literal(1))
                    .where(
                            cb.equal(edge.get("feedbackId"), feedback.get("id")),
                            cb.equal(edge.get("workspaceId"), feedback.get("workspaceId")),
                            cb.equal(result.get("id"), edge.get("resultId")),
                            cb.equal(result.get("workspaceId"), edge.get("workspaceId")),
                            cb.equal(source.get("id"), result.get("reviewId")),
                            cb.equal(source.get("workspaceId"), result.get("workspaceId")),
                            cb.equal(source.get("audience"), ReviewAudience.TEAM));
            return cb.and(cb.not(cb.exists(own)), cb.not(cb.exists(basis)));
        };
    }
}
