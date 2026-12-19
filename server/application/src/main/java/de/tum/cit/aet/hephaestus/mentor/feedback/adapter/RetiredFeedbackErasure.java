package de.tum.cit.aet.hephaestus.mentor.feedback.adapter;

import de.tum.cit.aet.hephaestus.mentor.advice.AdviceRedaction;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopyCleanupCustody;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackLineages;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.AdviceStaleCause;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackErasure;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Answers Reviews' {@link FeedbackErasure} with the mentor's own rules for copies and advice. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class RetiredFeedbackErasure implements FeedbackErasure {
    private final FeedbackLineages lineages;
    private final FeedbackCopyCleanupCustody custody;
    private final AdviceRedaction advice;

    @Override
    public void requireAcknowledged(long workspaceId, Collection<UUID> feedbackIds) {
        custody.release(workspaceId, feedbackIds);
    }

    @Override
    public List<UUID> lockForErasure(long workspaceId, Collection<UUID> feedbackIds) {
        return lineages.lockForErasure(workspaceId, feedbackIds);
    }

    @Override
    public void beforeResultsDeleted(long workspaceId, Collection<UUID> resultIds, AdviceStaleCause cause) {
        advice.beforeResultsDeleted(workspaceId, resultIds, cause);
    }

    @Override
    public List<Long> workspacesWithExpired(Instant cutoff) {
        return lineages.workspacesWithExpired(cutoff);
    }

    @Override
    public void deleteExpired(long workspaceId, Instant cutoff) {
        lineages.deleteExpired(workspaceId, cutoff);
    }
}
