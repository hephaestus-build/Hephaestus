package de.tum.cit.aet.hephaestus.mentoring.feedback;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import jakarta.persistence.EntityManager;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** The feedback counts of the review pages, per state, in one read each. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ReviewFeedbackCountQuery {
    /** A copy in a person's conversation is private, including its existence. */
    private static final Set<FeedbackDestination> SHARED =
            Set.of(FeedbackDestination.ON_WORK, FeedbackDestination.PRACTICE_PAGE);

    private final EntityManager entities;

    /** The available feedback of each review, per state. */
    List<StateCount> ofReviews(long workspaceId, Collection<UUID> reviewIds) {
        return entities.createQuery("""
                        SELECT new de.tum.cit.aet.hephaestus.mentoring.feedback.ReviewFeedbackCountQuery$StateCount(
                            f.reviewId, f.state, COUNT(f))
                        FROM Feedback f WHERE f.workspaceId = :workspaceId AND f.reviewId IN (:ids)
                          AND f.destination IN (:destinations)
                        GROUP BY f.reviewId, f.state
                        """, StateCount.class)
                .setParameter("workspaceId", workspaceId)
                .setParameter("ids", reviewIds)
                .setParameter("destinations", SHARED)
                .getResultList();
    }

    /** The distinct available feedback that rests on each result, per state. */
    List<StateCount> ofResults(long workspaceId, Collection<UUID> resultIds) {
        return entities.createQuery("""
                        SELECT new de.tum.cit.aet.hephaestus.mentoring.feedback.ReviewFeedbackCountQuery$StateCount(
                            s.resultId, f.state, COUNT(DISTINCT f))
                        FROM Feedback f JOIN TextSource s ON s.feedbackId = f.id AND s.workspaceId = f.workspaceId
                        WHERE f.workspaceId = :workspaceId AND s.resultId IN (:ids)
                          AND f.destination IN (:destinations)
                        GROUP BY s.resultId, f.state
                        """, StateCount.class)
                .setParameter("workspaceId", workspaceId)
                .setParameter("ids", resultIds)
                .setParameter("destinations", SHARED)
                .getResultList();
    }

    /** How much feedback in one state a review or a result has. */
    record StateCount(UUID owner, FeedbackState state, long count) {}
}
