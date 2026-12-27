package de.tum.cit.aet.hephaestus.mentor.feedback.delivery;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.delivery.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.delivery.action.AgentActions;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopy;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopyReadback;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopyRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackStoreService;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackVisibilityService;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Objects;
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

    // Only a new request clears the policy refusal. The provider may still owe an earlier write its answer.
    static boolean restoreBlocked(FeedbackCopy copy) {
        return copy.getState() == FeedbackCopyState.RETRACTED
                && (copy.getStopReason() != null
                        || (copy.getLastError() != null && copy.getReadback() != FeedbackCopyReadback.TRANSIENT));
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
     * restore is recorded on the copy, without changing the provider readback. Only a new request
     * can restore it.
     */
    @Transactional
    public CorrectionAdmission admitCorrection(
            long workspaceId, UUID feedbackId, ActionAttempt owner, UUID copyId, boolean restore) {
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
        if (copies.findByIdAndWorkspaceId(copyId, workspaceId)
                .filter(FeedbackCopy::deletedOnWork)
                .isPresent()) return CorrectionAdmission.SKIPPED;
        if (!restore) return CorrectionAdmission.ADMITTED;
        // A withdrawal, a mark or a removal that committed during the waits means the copy no longer asks for a
        // restore.
        if (visibility.withdrawn(workspaceId, feedbackId)
                || copies.copyIdsToRemove(workspaceId, feedbackId).contains(copyId)) return CorrectionAdmission.SKIPPED;
        var check = store.check(row);
        if (check.allowed()) return CorrectionAdmission.ADMITTED;
        copies.refuseRestore(
                workspaceId,
                feedbackId,
                copyId,
                Objects.requireNonNull(check.reason()).name());
        return CorrectionAdmission.SKIPPED;
    }

    private boolean owns(ActionAttempt owner) {
        return actions.holds(owner);
    }
}
