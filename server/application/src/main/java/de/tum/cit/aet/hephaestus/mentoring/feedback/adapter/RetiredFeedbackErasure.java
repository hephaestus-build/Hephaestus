package de.tum.cit.aet.hephaestus.mentoring.feedback.adapter;

import de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackCopyCleanupCustody;
import de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackLineages;
import de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackErasure;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultErasureCause;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Answers Reviews' {@link FeedbackErasure} with the mentor's own rules for its copies. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class RetiredFeedbackErasure implements FeedbackErasure {
    private final FeedbackRepository feedback;
    private final FeedbackLineages lineages;
    private final FeedbackCopyCleanupCustody custody;

    @Override
    public void requireAcknowledged(long workspaceId, Collection<UUID> feedbackIds) {
        custody.release(workspaceId, feedbackIds);
    }

    @Override
    public List<Long> workspacesWithExpired(Instant cutoff) {
        return lineages.workspacesWithExpired(cutoff);
    }

    @Override
    public void deleteExpired(long workspaceId, Instant cutoff) {
        lineages.deleteExpired(workspaceId, cutoff);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public int eraseBasedOn(long workspaceId, Collection<UUID> resultIds, ResultErasureCause cause) {
        var ids =
                lineages.lockForErasure(workspaceId, feedback.idsBasedOn(workspaceId, resultIds.toArray(UUID[]::new)));
        if (ids.isEmpty()) return 0;
        return lineages.erase(workspaceId, ids);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireWorkspaceAcknowledged(long workspaceId) {
        custody.release(workspaceId, feedback.idsOfWorkspace(workspaceId));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public int deleteWorkspaceFeedback(long workspaceId) {
        return lineages.erase(workspaceId, feedback.idsOfWorkspace(workspaceId));
    }
}
