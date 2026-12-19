package de.tum.cit.aet.hephaestus.mentor.practices.feedback;

import de.tum.cit.aet.hephaestus.reviews.practices.review.TeamAudience;
import de.tum.cit.aet.hephaestus.reviews.practices.review.TeamReviewCriteria;
import java.util.Objects;
import org.springframework.data.jpa.domain.Specification;

/** {@link TeamAudience#FEEDBACK} as Criteria, for the feedback reads that the mentor builds as a {@link Specification}. */
public final class TeamFeedbackAudience {
    private TeamFeedbackAudience() {}

    public static Specification<Feedback> feedbackShown() {
        return (feedback, criteria, cb) -> {
            var query = Objects.requireNonNull(criteria);
            var basis = query.subquery(Integer.class);
            var edge = basis.from(FeedbackBasis.class);
            basis.select(cb.literal(1))
                    .where(
                            cb.equal(edge.get("feedbackId"), feedback.get("id")),
                            cb.equal(edge.get("workspaceId"), feedback.get("workspaceId")),
                            TeamReviewCriteria.result(basis, cb, edge.get("resultId"), edge.get("workspaceId")));
            return cb.and(
                    cb.not(TeamReviewCriteria.review(query, cb, feedback.get("reviewId"), feedback.get("workspaceId"))),
                    cb.not(cb.exists(basis)));
        };
    }
}
