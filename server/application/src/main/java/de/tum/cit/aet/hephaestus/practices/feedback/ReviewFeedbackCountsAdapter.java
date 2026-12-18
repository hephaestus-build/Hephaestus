package de.tum.cit.aet.hephaestus.practices.feedback;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.feedback.dto.ReviewFeedbackCountsDTO;
import de.tum.cit.aet.hephaestus.practices.review.ReviewFeedbackCounts;
import de.tum.cit.aet.hephaestus.practices.review.TeamContent;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackState;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
class ReviewFeedbackCountsAdapter implements ReviewFeedbackCounts {
    private final ReviewFeedbackCountRepository counts;

    @Override
    public Map<UUID, ReviewFeedbackCountsDTO> byReview(
            long workspaceId, Collection<UUID> reviewIds, TeamContent content, boolean member) {
        return tally(
                counts.reviewCounts(workspaceId, reviewIds, content.endedReviewsParameter()),
                ReviewFeedbackCountRepository.ReviewStateCount::getReviewId,
                member);
    }

    @Override
    public Map<UUID, ReviewFeedbackCountsDTO> byResult(
            long workspaceId, Collection<UUID> resultIds, TeamContent content, boolean member) {
        return tally(
                counts.resultCounts(workspaceId, resultIds, content.endedReviewsParameter()),
                ReviewFeedbackCountRepository.ResultStateCount::getResultId,
                member);
    }

    private static <R extends ReviewFeedbackCountRepository.StateCount> Map<UUID, ReviewFeedbackCountsDTO> tally(
            List<R> rows, Function<R, UUID> owner, boolean member) {
        var byOwner = new HashMap<UUID, Map<FeedbackState, Integer>>();
        for (var row : rows) {
            // The member routes show the feedback states that a developer can see. An owner with only other states
            // stays absent, as one without feedback.
            if (member && !FeedbackState.VISIBLE_TO_DEVELOPER.contains(row.getState())) continue;
            byOwner.computeIfAbsent(owner.apply(row), ignored -> new EnumMap<>(FeedbackState.class))
                    .put(row.getState(), Math.toIntExact(row.getCount()));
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
