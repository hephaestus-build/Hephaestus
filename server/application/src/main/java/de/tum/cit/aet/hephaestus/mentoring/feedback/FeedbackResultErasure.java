package de.tum.cit.aet.hephaestus.mentoring.feedback;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelectionIncomplete;
import de.tum.cit.aet.hephaestus.actions.action.AgentActions;
import de.tum.cit.aet.hephaestus.actions.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.step.PrivateFeedbackCalls;
import java.util.Collection;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Feedback lasts no longer than the results it cites. A person's erasure freezes its feedback selection when it is
 * admitted, so feedback composed later from a frozen result is not in it (#5350). The step that deletes the results
 * calls this first, in the same transaction. It also names the feedback that copied the person while its results stay.
 *
 * <p>The step first locks the results in the id order of every deletion of results. A feedback write that waits on one
 * finds it gone, and a write that committed first is found by its basis. Then the feedback and its copies are locked, in
 * the order of {@link FeedbackCopyCleanupCustody}. Feedback goes with its whole quiet-edit lineage, because a withdrawal
 * of one revision hides the later ones (ADR 0184).
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class FeedbackResultErasure {
    private final ResultRepository results;
    private final FeedbackRepository feedback;
    private final FeedbackLineages lineages;
    private final FeedbackCopyRepository copies;
    private final AgentActions actions;
    private final PrivateFeedbackCalls privateCalls;

    /** Locks every result that the step reads, before it looks for their feedback. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockResults(long workspaceId, Collection<UUID> resultIds) {
        results.lockInIdOrder(workspaceId, distinct(resultIds));
    }

    /** Each result that one of these replaced stays replaced when the step deletes these. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void keepReplaced(long workspaceId, Collection<UUID> resultIds) {
        results.keepReplaced(workspaceId, distinct(resultIds));
    }

    /**
     * Deletes the lineages of the feedback that cites these results and of the named feedback, with their basis, copies, sends, decisions
     * and responses, and returns how many. Feedback with a copy that may be outside Hephaestus refuses the step instead:
     * the frozen selection does not name that copy, so the erasure cannot ask for its removal. Resume rebuilds the
     * selection, which then lists it ({@link PersonDataSelectionIncomplete}).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public int delete(long workspaceId, Collection<UUID> resultIds, Collection<UUID> feedbackIds) {
        privateCalls.clearEarlierResults(workspaceId, resultIds);
        var citing = lineages.lock(
                workspaceId, feedback.namedOrCitingResults(workspaceId, distinct(feedbackIds), distinct(resultIds)));
        if (citing.isEmpty()) return 0;
        for (UUID id : citing)
            for (var copy : copies.lockByFeedbackId(workspaceId, id))
                if (mayBeOutside(copy))
                    throw new PersonDataSelectionIncomplete("Feedback composed after the erasure was admitted has a"
                            + " copy outside Hephaestus that the erasure's selection does not name.");
        ErasedFeedbackWrites.release(actions, workspaceId, citing);
        return lineages.erase(workspaceId, citing);
    }

    /**
     * Ends the hold that the uncertain writes of these feedback have on later sends, also of feedback that is gone
     * already. A person's erasure calls it after {@link #delete}, because its selection can name feedback that an
     * earlier pass deleted.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void releaseWrites(long workspaceId, Collection<UUID> feedbackIds) {
        ErasedFeedbackWrites.release(actions, workspaceId, feedbackIds);
    }

    private static UUID[] distinct(Collection<UUID> ids) {
        return ids.stream().distinct().toArray(UUID[]::new);
    }

    /** A copy that posted, or whose write started, unless readback proved it absent. */
    private static boolean mayBeOutside(FeedbackCopy copy) {
        boolean absent = (copy.getState() == FeedbackCopyState.FAILED || copy.getState() == FeedbackCopyState.WITHHELD)
                && copy.getReadback() == FeedbackCopyReadback.ABSENT;
        return copy.needsRemoval()
                || copy.located()
                || (!absent
                        && (copy.getPostedAt() != null
                                || copy.getWriteStartedAt() != null
                                || copy.getState() == FeedbackCopyState.WRITE_STARTED));
    }
}
