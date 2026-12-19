package de.tum.cit.aet.hephaestus.mentor.practices.feedback;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.practices.feedback.dto.ReviewFeedbackCountsDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewFeedbackCounts;
import de.tum.cit.aet.hephaestus.reviews.practices.review.TeamContent;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.FeedbackState;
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
    public Map<UUID, ReviewFeedbackCountsDTO> byReview(
            long workspaceId, Collection<UUID> reviewIds, TeamContent content, boolean member) {
        return tally(counts.ofReviews(workspaceId, reviewIds, content), member);
    }

    @Override
    public Map<UUID, ReviewFeedbackCountsDTO> byResult(
            long workspaceId, Collection<UUID> resultIds, TeamContent content, boolean member) {
        return tally(counts.ofResults(workspaceId, resultIds, content), member);
    }

    private static Map<UUID, ReviewFeedbackCountsDTO> tally(
            List<ReviewFeedbackCountQuery.StateCount> rows, boolean member) {
        var byOwner = new HashMap<UUID, Map<FeedbackState, Integer>>();
        for (var row : rows) {
            // The member routes show the feedback states that a developer can see. An owner with only other states
            // stays absent, as one without feedback.
            if (member && !FeedbackState.VISIBLE_TO_DEVELOPER.contains(row.state())) continue;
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
