package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.reviews.feedback.dto.ReviewFeedbackCountsDTO;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import org.springframework.modulith.NamedInterface;

/** The feedback counts that the review pages show. The mentor owns feedback, so it counts; each read is one query. */
@NamedInterface(name = "review", propagate = false)
public interface ReviewFeedbackCounts {
    /** The feedback of each review, per state. A review without feedback is absent. */
    Map<UUID, ReviewFeedbackCountsDTO> byReview(long workspaceId, Collection<UUID> reviewIds);

    /** The distinct feedback that rests on each result, per state. A result without feedback is absent. */
    Map<UUID, ReviewFeedbackCountsDTO> byResult(long workspaceId, Collection<UUID> resultIds);
}
