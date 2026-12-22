package de.tum.cit.aet.hephaestus.mentor.feedback.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonFeedbackAnswerRedaction;
import de.tum.cit.aet.hephaestus.mentor.advice.AdviceRedaction;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopyCleanupCustody;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopyLocations;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopyRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackLineages;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.AdviceStaleCause;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackErasure;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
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
    private final FeedbackLineages lineages;
    private final FeedbackCopyCleanupCustody custody;
    private final FeedbackCopyRepository copies;
    private final FeedbackCopyLocations locations;
    private final AdviceRedaction advice;
    private final PersonFeedbackAnswerRedaction answers;

    @Override
    public void requireAcknowledged(long workspaceId, Collection<UUID> feedbackIds) {
        custody.release(workspaceId, feedbackIds);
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

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public int eraseBasedOn(long workspaceId, Collection<UUID> resultIds, AdviceStaleCause cause) {
        var ids =
                lineages.lockForErasure(workspaceId, feedback.idsBasedOn(workspaceId, resultIds.toArray(UUID[]::new)));
        advice.beforeResultsDeleted(workspaceId, resultIds, cause);
        if (ids.isEmpty()) return 0;
        if (cause != AdviceStaleCause.RETENTION) redactChatAnswers(workspaceId, ids);
        return feedback.deleteByWorkspaceIdAndIds(workspaceId, ids.toArray(UUID[]::new));
    }

    /** After the results and the advice are locked, as the person erasure orders them, and before the copies go. */
    private void redactChatAnswers(long workspaceId, List<UUID> feedbackIds) {
        var turns = new LinkedHashSet<UUID>();
        var entries = new LinkedHashSet<UUID>();
        for (var copy : copies.chatCopiesOf(workspaceId, feedbackIds.toArray(UUID[]::new))) {
            UUID turn = copy.getTurn();
            UUID entry = copy.getEntry();
            if (turn != null) turns.add(turn);
            if (entry != null) entries.add(entry);
        }
        if (!turns.isEmpty() || !entries.isEmpty())
            answers.redact(answers.claimedAnswers(Map.of(workspaceId, turns), entries, null));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireWorkspaceAcknowledged(long workspaceId) {
        custody.release(workspaceId, feedback.idsOfWorkspace(workspaceId));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public int deleteWorkspaceFeedback(long workspaceId) {
        int deleted = feedback.deleteOfWorkspace(workspaceId);
        // Also the places that the cleanups before this one kept.
        locations.deleteWorkspace(workspaceId);
        return deleted;
    }
}
