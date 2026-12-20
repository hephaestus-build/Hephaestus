package de.tum.cit.aet.hephaestus.mentor.feedback.adapter;

import de.tum.cit.aet.hephaestus.mentor.advice.AdviceRedaction;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopyCleanupCustody;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.AdviceStaleCause;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackErasure;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Answers Reviews' {@link FeedbackErasure} with the mentor's own rules for copies and advice. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class RetiredFeedbackErasure implements FeedbackErasure {
    private final FeedbackRepository feedback;
    private final FeedbackCopyCleanupCustody custody;
    private final AdviceRedaction advice;

    @Override
    public void requireAcknowledged(long workspaceId, Collection<UUID> feedbackIds) {
        custody.requireAcknowledged(workspaceId, feedbackIds);
    }

    @Override
    public void beforeResultsDeleted(long workspaceId, Collection<UUID> resultIds, AdviceStaleCause cause) {
        advice.beforeResultsDeleted(workspaceId, resultIds, cause);
    }

    @Override
    public List<Long> workspacesWithExpired(Instant cutoff) {
        return feedback.workspacesWithExpiredFeedback(cutoff);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public int eraseExpired(long workspaceId, Instant cutoff, int limit) {
        var ids = feedback.expiredIds(workspaceId, cutoff, limit);
        if (ids.isEmpty()) return 0;
        custody.requireAcknowledged(workspaceId, ids);
        feedback.deleteByWorkspaceIdAndIds(workspaceId, ids.toArray(UUID[]::new));
        return ids.size();
    }
}
