package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.history.ReviewFeedbackTabCount;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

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
                        scope.to()));
    }
}
