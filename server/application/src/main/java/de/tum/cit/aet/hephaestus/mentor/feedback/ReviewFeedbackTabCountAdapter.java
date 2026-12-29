package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewFeedbackTabCount;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

// Apart from ReviewFeedbackCountsAdapter: FeedbackReadService reads results through FeedbackViews, whose
// implementation takes ReviewFeedbackCounts through ReviewResultQueryService, so one adapter for both ports would
// close a constructor cycle.
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ReviewFeedbackTabCountAdapter implements ReviewFeedbackTabCount {
    private final FeedbackReadService feedback;

    @Override
    public long count(long workspaceId, Scope scope) {
        return feedback.count(
                workspaceId,
                new FeedbackQueryFilter(
                        scope.reviewId(),
                        scope.itemId(),
                        scope.itemKind(),
                        scope.practiceSlug(),
                        scope.groupSlug(),
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        scope.from(),
                        scope.to(),
                        null,
                        null));
    }
}
