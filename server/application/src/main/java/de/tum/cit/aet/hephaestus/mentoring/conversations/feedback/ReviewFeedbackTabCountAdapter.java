package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.CheckReaders;
import de.tum.cit.aet.hephaestus.reviews.history.ReviewFeedbackTabCount;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ReviewFeedbackTabCountAdapter implements ReviewFeedbackTabCount {
    private final FeedbackReadService feedback;
    private final CheckReaders readers;

    @Override
    public long count(long workspaceId, long reader, Scope scope) {
        var filter = new FeedbackQueryFilter(
                scope.reviewId(),
                scope.itemId(),
                scope.itemKind(),
                scope.practiceSlug(),
                null,
                null,
                null,
                scope.from(),
                scope.to());
        return readers.withQuotes(workspaceId, reader, access -> feedback.count(workspaceId, filter, access));
    }
}
