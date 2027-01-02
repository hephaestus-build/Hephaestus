package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.adapter;

import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackCopyCleanupCustody;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackLineages;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ErasedPlanWords;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckErasureCause;
import de.tum.cit.aet.hephaestus.reviews.privacy.spi.FeedbackErasure;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Answers Reviews' {@link FeedbackErasure} with the rules in Mentoring for its copies. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class RetiredFeedbackErasure implements FeedbackErasure {
    private final FeedbackRepository feedback;
    private final FeedbackLineages lineages;
    private final FeedbackCopyCleanupCustody custody;
    private final ErasedPlanWords planWords;

    @Override
    public void holdPlans(long workspaceId, Collection<Long> itemIds) {
        planWords.hold(workspaceId, itemIds);
    }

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
    public int eraseBasedOn(long workspaceId, Collection<UUID> checkIds, Sighted sighted, CheckErasureCause cause) {
        var basedOn = lineages.lock(workspaceId, feedback.idsBasedOn(workspaceId, checkIds.toArray(UUID[]::new)));
        // The number of an item comes after the feedback, and before the placements and the actions of its copies.
        planWords.forget(workspaceId, sighted.items(), sighted.problems());
        if (basedOn.isEmpty()) return 0;
        return lineages.erase(workspaceId, lineages.lockForErasure(workspaceId, basedOn));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void forgetWords(long workspaceId, Sighted sighted) {
        planWords.forget(workspaceId, sighted.items(), sighted.problems());
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireWorkspaceAcknowledged(long workspaceId) {
        custody.releaseWorkspace(workspaceId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public int deleteWorkspaceFeedback(long workspaceId) {
        // The delete takes the placements first. The end of a send holds its feedback before them, so the purge must
        // too.
        return lineages.erase(workspaceId, lineages.lock(workspaceId, feedback.idsOfWorkspace(workspaceId)));
    }
}
