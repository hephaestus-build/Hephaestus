package de.tum.cit.aet.hephaestus.practices.feedback.delivery;

import de.tum.cit.aet.hephaestus.core.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.core.action.AgentActions;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.feedback.FeedbackCopy;
import de.tum.cit.aet.hephaestus.practices.feedback.FeedbackCopyReadback;
import de.tum.cit.aet.hephaestus.practices.feedback.FeedbackCopyRepository;
import de.tum.cit.aet.hephaestus.practices.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.practices.feedback.FeedbackStoreService;
import de.tum.cit.aet.hephaestus.practices.feedback.FeedbackVisibilityService;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackStopReason;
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
    private final PersonDataWriteFence privacy;
    private final FeedbackRepository feedback;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void correction(long workspaceId, UUID feedbackId, ActionAttempt owner, UUID copyId, String state) {
        store.lock(workspaceId, feedbackId);
        if (owns(owner)) copies.confirmCorrection(workspaceId, feedbackId, copyId, state);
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

    /** The error a refused restore leaves on its copy. */
    static final String RESTORE_REFUSED = "Access changed before the restore, so this copy stays withdrawn.";

    // A correction of another copy must not retry a permanent refusal or replace it with a transient error.
    static boolean restoreBlocked(FeedbackCopy copy) {
        return copy.getState() == FeedbackCopyState.RETRACTED
                && copy.getLastError() != null
                && copy.getReadback() != FeedbackCopyReadback.TRANSIENT;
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
     * withholds the feedback with {@code PERSON_SUPPRESSED}. A removal goes out whatever the access is now. A restore
     * adds the copy back, so its access check comes after the waits for the developer and the feedback row. A refused
     * restore is recorded on the copy, and a copy with a recorded error asks for no more corrections: only a new request
     * can restore it.
     */
    @Transactional
    public CorrectionAdmission admitCorrection(
            long workspaceId, UUID feedbackId, ActionAttempt owner, UUID copyId, boolean restore) {
        var recipient = feedback.developerOf(feedbackId, workspaceId);
        if (recipient.isEmpty()) return CorrectionAdmission.STOPPED;
        boolean admitted = privacy.holdForAccountWrite(recipient.get());
        var row = store.lock(workspaceId, feedbackId);
        if (row.getDeveloperId() != recipient.get())
            throw new IllegalStateException("The feedback changed its developer.");
        if (!owns(owner)) return CorrectionAdmission.STOPPED;
        if (!admitted) {
            store.withhold(row, FeedbackStopReason.PERSON_SUPPRESSED);
            return CorrectionAdmission.STOPPED;
        }
        if (!restore) return CorrectionAdmission.ADMITTED;
        // A withdrawal or mark that committed during the waits means the copy no longer asks for a restore.
        if (visibility.withdrawn(workspaceId, feedbackId)
                || copies.incorrectCopyIds(workspaceId, feedbackId).contains(copyId))
            return CorrectionAdmission.SKIPPED;
        if (store.check(row, true).allowed()) return CorrectionAdmission.ADMITTED;
        copies.recordError(workspaceId, feedbackId, copyId, null, null, RESTORE_REFUSED);
        return CorrectionAdmission.SKIPPED;
    }

    private boolean owns(ActionAttempt owner) {
        return actions.holds(owner);
    }
}
