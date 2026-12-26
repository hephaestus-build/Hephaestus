package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.reviews.feedback.dto.ReviewFeedbackCountsDTO;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import org.springframework.modulith.NamedInterface;

/**
 * The feedback counts that the review pages show. The mentor owns feedback and the rule of which states a developer may
 * learn of, so it reads and filters the counts; each read is one query.
 *
 * <p>The caller decides the audience: it passes only reviews or results that the reader may read, by workspace and team
 * membership, and a review summary emits its counts only for SHOWN content. The counts themselves apply only the rule of
 * {@link TeamAudience#FEEDBACK_AVAILABLE}, through {@link TeamContent#endedReview} and {@link TeamContent#endedResult},
 * so they take nothing from {@code content} but its ended reviews.
 */
@NamedInterface(name = "review", propagate = false)
public interface ReviewFeedbackCounts {
    /**
     * The available feedback of each review, per state. On the member routes, only the
     * states that a developer may learn of. A review without such feedback is absent.
     */
    Map<UUID, ReviewFeedbackCountsDTO> byReview(
            long workspaceId, Collection<UUID> reviewIds, TeamContent content, boolean member);

    /**
     * The distinct available feedback that rests on each result, per state. On the
     * member routes, only the states that a developer may learn of. A result without such feedback is absent.
     */
    Map<UUID, ReviewFeedbackCountsDTO> byResult(
            long workspaceId, Collection<UUID> resultIds, TeamContent content, boolean member);
}
