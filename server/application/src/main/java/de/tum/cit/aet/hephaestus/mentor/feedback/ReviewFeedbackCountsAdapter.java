package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.feedback.dto.ReviewFeedbackCountsDTO;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewFeedbackCounts;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
class ReviewFeedbackCountsAdapter implements ReviewFeedbackCounts {
    private final ReviewFeedbackCountQuery counts;

    @Override
    public Map<UUID, ReviewFeedbackCountsDTO> byReview(long workspaceId, Collection<UUID> reviewIds) {
        return tally(counts.ofReviews(workspaceId, reviewIds));
    }

    @Override
    public Map<UUID, ReviewFeedbackCountsDTO> byResult(long workspaceId, Collection<UUID> resultIds) {
        return tally(counts.ofResults(workspaceId, resultIds));
    }

    private static Map<UUID, ReviewFeedbackCountsDTO> tally(List<ReviewFeedbackCountQuery.StateCount> rows) {
        var byOwner = new HashMap<UUID, Map<FeedbackState, Integer>>();
        for (var row : rows) {
            byOwner.computeIfAbsent(row.owner(), ignored -> new EnumMap<>(FeedbackState.class))
                    .put(row.state(), Math.toIntExact(row.count()));
        }
        var tallies = new HashMap<UUID, ReviewFeedbackCountsDTO>();
        byOwner.forEach((id, states) -> tallies.put(id, counts(states)));
        return tallies;
    }

    private static ReviewFeedbackCountsDTO counts(Map<FeedbackState, Integer> counts) {
        return new ReviewFeedbackCountsDTO(
                counts.getOrDefault(FeedbackState.READY, 0),
                counts.getOrDefault(FeedbackState.DELIVERED, 0),
                counts.getOrDefault(FeedbackState.UNCONFIRMED, 0),
                counts.getOrDefault(FeedbackState.WITHHELD, 0),
                counts.getOrDefault(FeedbackState.REJECTED, 0),
                counts.getOrDefault(FeedbackState.REPLACED, 0),
                counts.getOrDefault(FeedbackState.FAILED, 0));
    }
}
