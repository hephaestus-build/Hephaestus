package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.delivery;

import de.tum.cit.aet.hephaestus.context.commands.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.context.commands.action.AgentActions;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackCopy;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackCopyReadback;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackCopyRepository;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackStoreService;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackVisibilityService;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.MarkRemovalScope;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The transactions of {@link PostedCopyCorrector}. Each one runs under the feedback lock, and only for the send that
 * holds the action.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class CopyCorrectionTransactions {
    private final FeedbackStoreService store;
    private final FeedbackCopyRepository copies;
    private final AgentActions actions;
    private final FeedbackVisibilityService visibility;
    private final Removals removals;
    private final FeedbackRepository feedback;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void correction(long workspaceId, UUID feedbackId, ActionAttempt owner, UUID copyId, String state) {
        store.lock(workspaceId, feedbackId);
        if (owns(owner)) copies.confirmCorrection(workspaceId, feedbackId, copyId, state);
    }

    /** A retraction found that the provider no longer has the comment. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void missingComment(long workspaceId, UUID feedbackId, ActionAttempt owner, UUID copyId) {
        store.lock(workspaceId, feedbackId);
        if (!owns(owner)) return;
        var copy = copies.lockByFeedbackId(workspaceId, feedbackId).stream()
                .filter(c -> c.getId().equals(copyId))
                .findFirst()
                .orElseThrow();
        if (copy.getRemovalAskedAt() != null) {
            copies.confirmCorrection(workspaceId, feedbackId, copyId, FeedbackCopyState.RETRACTED.name());
            return;
        }
        // A missing comment settles the earlier uncertain restore. Keep the posting receipt as prior advice.
        if (copy.restoreUnconfirmed())
            copies.confirmCorrection(workspaceId, feedbackId, copyId, FeedbackCopyState.POSTED.name());
        var ref = copy.getExternalRef();
        if (ref != null) copies.removed(workspaceId, List.of(feedbackId), List.of(ref));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void correctionError(
            long workspaceId,
            UUID feedbackId,
            ActionAttempt owner,
            UUID copyId,
            @Nullable FeedbackCopyReadback readback,
            String error) {
        store.lock(workspaceId, feedbackId);
        if (owns(owner))
            copies.recordError(workspaceId, feedbackId, copyId, null, readback == null ? null : readback.name(), error);
    }

    /**
     * Records that the provider keeps a posted copy from the current account, because another account wrote it. The
     * copy keeps its state. A new request can correct it once the workspace uses the earlier account again. The refusal
     * says nothing about an earlier restore, so a retracted copy keeps the record that its words may be back.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void writtenByAnotherAccount(long workspaceId, UUID feedbackId, ActionAttempt owner, UUID copyId) {
        store.lock(workspaceId, feedbackId);
        if (!owns(owner)) return;
        var copy = copies.findByIdAndWorkspaceId(copyId, workspaceId).orElseThrow();
        var readback = copy.getState() == FeedbackCopyState.RETRACTED ? copy.getReadback() : null;
        copies.recordError(
                workspaceId,
                feedbackId,
                copyId,
                FeedbackStopReason.WRITTEN_BY_ANOTHER_ACCOUNT.name(),
                readback == null ? null : readback.name(),
                "Another account than the current one wrote the posted copy.");
    }

    /** The developer can ask for the removal while the provider edits the comment. Then the comment is still there. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void oweRemovalAskedMeanwhile(long workspaceId, UUID feedbackId, ActionAttempt owner, UUID copyId) {
        store.lock(workspaceId, feedbackId);
        if (owns(owner)) copies.oweRemoval(workspaceId, feedbackId, copyId);
    }

    /** What {@link #admitCorrection} decided for one copy. */
    public enum CorrectionAdmission {
        /** The correction's provider write may start. */
        ADMITTED,
        /** This copy gets no write now. The send goes on with its other copies. */
        SKIPPED,
        /** The send stops: it no longer holds its action, or it cannot hold the developer's data. */
        STOPPED
    }

    /**
     * Admits the provider correction of one copy. The corrector calls it as the proof of the action's write fence
     * ({@link ActionAttempt.Fence#beginWrite(BooleanSupplier)}), so the action's write start commits with this decision.
     * It holds the developer's person-data write fence, which commits before the provider call. A refused hold
     * withholds the feedback with {@code PERSON_SUPPRESSED}. A removal goes out whatever the access is now.
     */
    @Transactional
    public CorrectionAdmission admitCorrection(long workspaceId, UUID feedbackId, ActionAttempt owner, UUID copyId) {
        var recipient = feedback.developerOf(feedbackId, workspaceId);
        if (recipient.isEmpty()) return CorrectionAdmission.STOPPED;
        boolean admitted = removals.holdForAccount(recipient.get(), Removals.AccountWrite.CONTENT);
        var row = store.lock(workspaceId, feedbackId);
        if (row.getDeveloperId() != recipient.get())
            throw new IllegalStateException("The feedback changed its developer.");
        if (!owns(owner)) return CorrectionAdmission.STOPPED;
        if (!admitted) {
            store.withhold(row, FeedbackStopReason.PERSON_SUPPRESSED);
            // Without an error the copy still asks for its correction, and the end of this send queues the next one.
            boolean withdrawn = visibility.withdrawn(workspaceId, feedbackId);
            var removed = copies.copyIdsToRemove(workspaceId, feedbackId);
            for (var copy : copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspaceId, feedbackId))
                if ((!copy.deletedOnWork()
                                && copy.getState() == FeedbackCopyState.POSTED
                                && (withdrawn || removed.contains(copy.getId())))
                        || copy.needsRemoval()
                        || copy.restoreUnconfirmed())
                    copies.recordError(
                            workspaceId,
                            feedbackId,
                            copy.getId(),
                            null,
                            FeedbackCopyReadback.TRANSIENT.name(),
                            "The correction could not start.");
            return CorrectionAdmission.STOPPED;
        }

        var copy = copies.findByIdAndWorkspaceId(copyId, workspaceId).orElse(null);
        var marked = copies.incorrectCopyIds(workspaceId, feedbackId);
        return copy != null
                        && owesRemoval(
                                copy,
                                marked.contains(copyId),
                                visibility.withdrawn(workspaceId, feedbackId),
                                MarkRemovalScope.onlyMarked(owner))
                ? CorrectionAdmission.ADMITTED
                : CorrectionAdmission.SKIPPED;
    }

    static boolean owesRemoval(FeedbackCopy copy, boolean marked, boolean withdrawn, boolean onlyMarked) {
        return !copy.deletedOnWork()
                && (!onlyMarked || marked)
                && (copy.needsRemoval()
                        || ((copy.getState() == FeedbackCopyState.POSTED || copy.restoreUnconfirmed())
                                && (marked || withdrawn || copy.getRemovalAskedAt() != null)));
    }

    private boolean owns(ActionAttempt owner) {
        return actions.holds(owner);
    }
}
