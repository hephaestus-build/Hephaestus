package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.adapter;

import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.ExpiredReviewFeedback;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.page.RecurringFeedbackRows;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ErasedPlanWords;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.privacy.spi.FeedbackErasure;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Answers Reviews' {@link FeedbackErasure} with the words that the feedback plans hold and the records of what a person
 * was told.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class RetiredFeedbackErasure implements FeedbackErasure {
    private final ErasedPlanWords planWords;
    private final RecurringFeedbackRows pages;
    private final ExpiredReviewFeedback expired;

    @Override
    public List<Long> workspacesWithExpiredRecords(Instant cutoff) {
        return expired.workspaces(cutoff);
    }

    @Override
    public void deleteExpiredRecords(long workspaceId, Instant cutoff) {
        var _ = expired.delete(workspaceId, cutoff);
    }

    @Override
    public void holdPlans(long workspaceId, Collection<Long> itemIds) {
        planWords.hold(workspaceId, itemIds);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void forgetWords(long workspaceId, Sighted sighted) {
        planWords.forget(workspaceId, sighted.items(), sighted.problems());
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public int deleteWorkspaceFeedback(long workspaceId) {
        return pages.deleteWorkspace(workspaceId);
    }
}
