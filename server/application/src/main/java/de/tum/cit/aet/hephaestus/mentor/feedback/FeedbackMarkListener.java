package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendState;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheckStage;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultMarkChanged;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultMarkKind;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.node.ObjectNode;

@Service
@Transactional
@RequiredArgsConstructor
@ConditionalOnServerRole
public class FeedbackMarkListener {
    static final String AWAITING_WORK = "markRestorationAwaitingWork";

    private final FeedbackRepository feedback;
    private final FeedbackOutcomes outcomes;
    private final FeedbackBasisRepository basis;
    private final FeedbackCopyRepository copies;
    private final FeedbackVisibilityService visibility;
    private final FeedbackSendQueue sendQueue;
    private final FeedbackDeliveryPolicy policy;

    @EventListener
    public void marked(ResultMarkChanged mark) {
        if (mark.kind() != ResultMarkKind.INCORRECT) return;
        var ids = basis.findByWorkspaceIdAndResultId(mark.workspaceId(), mark.resultId()).stream()
                .map(TextSource::getFeedbackId)
                .distinct()
                .sorted(Comparator.comparing(UUID::toString))
                .toList();
        for (UUID id : ids) {
            var row = feedback.lockByIdAndWorkspaceId(id, mark.workspaceId())
                    .orElseThrow(() -> new EntityNotFoundException("Feedback", id.toString()));
            if (row.getDestination() == FeedbackDestination.ON_WORK) sendQueue.selectCorrections(row);
            if (mark.removed()) restore(row);
            else withholdIncorrect(row);
        }
    }

    private void withholdIncorrect(Feedback row) {
        long workspaceId = row.getWorkspaceId();
        UUID id = row.getId();
        var children = copies.lockByFeedbackId(workspaceId, id);
        boolean onWork = row.getDestination() == FeedbackDestination.ON_WORK;
        if (onWork) copies.withholdIncorrect(workspaceId, id);
        else copies.withholdPlanned(workspaceId, id, FeedbackStopReason.RESULT_MARKED_INCORRECT.name());
        var incorrect = copies.incorrectCopyIds(workspaceId, id);
        boolean posted = onWork
                && children.stream()
                        .anyMatch(c -> c.getState() == FeedbackCopyState.POSTED && incorrect.contains(c.getId()));
        // A found comment can need removal even when the mark withholds all the words of this feedback.
        if (!posted
                && row.getState() != FeedbackState.WITHHELD
                && (!onWork || basis.isIncorrect(workspaceId, id))
                && children.stream().noneMatch(c -> c.getState() == FeedbackCopyState.WRITE_STARTED)) {
            // Feedback that something else withheld keeps that reason, so the removal of the mark cannot show it.
            policy.withhold(row, FeedbackStopReason.RESULT_MARKED_INCORRECT);
        }
        if (onWork
                && children.stream()
                        .anyMatch(c -> incorrect.contains(c.getId())
                                && (c.needsRemoval()
                                        || (c.getState() == FeedbackCopyState.POSTED && !c.deletedOnWork())))) {
            var send = sendQueue.current(workspaceId, id);
            if (send.isEmpty() || send.get().getState() == FeedbackSendState.DONE)
                sendQueue.queue(row, FeedbackSendAction.RETRACT, FeedbackSendState.PENDING);
        }
    }

    /** Rechecks only a mark removal that explicitly waited for its work to become visible. */
    public void reconsider(long workspaceId, UUID id) {
        var row = feedback.lockByIdAndWorkspaceId(id, workspaceId).orElse(null);
        if (row != null && waitingForWork(row)) restore(row);
    }

    /**
     * Restores what no mark withholds any more. A mark that is removed while a send runs restores nothing at that
     * time. So the end of the send calls this, in its transaction.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void restoreUnmarked(long workspaceId, UUID id) {
        var row = feedback.lockByIdAndWorkspaceId(id, workspaceId).orElse(null);
        if (row == null) return;
        if (row.getDestination() != FeedbackDestination.ON_WORK) {
            restore(row);
            return;
        }
        var incorrect = copies.incorrectCopyIds(workspaceId, id);
        if (copies.lockByFeedbackId(workspaceId, id).stream()
                .anyMatch(copy -> copy.getState() == FeedbackCopyState.WITHHELD
                        && copy.getStopReason() == FeedbackStopReason.RESULT_MARKED_INCORRECT
                        && copy.getRemovalAskedAt() == null
                        && !incorrect.contains(copy.getId()))) restore(row);
    }

    private void restore(Feedback row) {
        long workspaceId = row.getWorkspaceId();
        UUID id = row.getId();
        boolean waiting = waitingForWork(row);
        if (row.getState() == FeedbackState.REPLACED || row.getState() == FeedbackState.REJECTED) {
            if (waiting) recordWaiting(row, false);
            // Newer feedback has the place of replaced feedback, so its copies stay unsent and only lose the mark.
            if (row.getState() == FeedbackState.REPLACED
                    && row.getDestination() == FeedbackDestination.ON_WORK
                    && copies.restoreUnsent(workspaceId, id) > 0) copies.withholdPlanned(workspaceId, id, null);
            return;
        }
        if (visibility.withdrawn(workspaceId, id)) {
            // Withdrawn feedback stays withdrawn, so its copies keep the reason of the removed mark.
            if (!waiting) return;
            recordWaiting(row, false);
            if (row.getState() == FeedbackState.WITHHELD)
                outcomes.update(
                        row, FeedbackState.WITHHELD, FeedbackStopReason.RESULT_MARKED_INCORRECT, row.getDeliveredAt());
            return;
        }
        if (row.getDestination() != FeedbackDestination.ON_WORK) {
            restorePrivate(row);
            return;
        }

        var children = copies.lockByFeedbackId(workspaceId, id);
        boolean correction = children.stream()
                .anyMatch(copy ->
                        copy.getState() == FeedbackCopyState.POSTED || copy.getState() == FeedbackCopyState.RETRACTED);
        var send = sendQueue.holdCurrent(workspaceId, id);
        boolean sendDone = send.isEmpty() || send.get().getState() == FeedbackSendState.DONE;
        if (!correction) {
            // The end of a send that runs restores the copies, and so does the end of a check that settles a write.
            if (send.filter(running -> running.getState() == FeedbackSendState.SENDING
                                    || running.getState() == FeedbackSendState.UNCERTAIN)
                            .isPresent()
                    || children.stream().anyMatch(copy -> copy.getState() == FeedbackCopyState.WRITE_STARTED)) return;
            if (!canRestoreUnsent(row, children, waiting)) {
                if (waiting) recordWaiting(row, false);
                joinOtherCopies(row, sendDone ? Optional.empty() : send);
                return;
            }
            if (!children.isEmpty() && children.stream().allMatch(copy -> copy.getRemovalAskedAt() != null)) {
                if (waiting) recordWaiting(row, false);
                policy.withhold(row, FeedbackStopReason.REACTED_DISAGREE);
                return;
            }
            if (sendQueue.superseded(row)) {
                // Without the mark, the newer feedback would have replaced this feedback before its first post.
                if (waiting) recordWaiting(row, false);
                policy.replaceUnsent(row);
                return;
            }
        }

        var target = sendQueue.workTarget(row);
        if (waiting && (target.isEmpty() || !sendDone)) return;
        var check = policy.check(row, FeedbackCheckStage.EGRESS);
        if (!check.allowed()) {
            var reason = Objects.requireNonNull(check.reason());
            if (reason == FeedbackStopReason.ITEM_NOT_VISIBLE) {
                if (!waiting) defer(row, correction);
                return;
            }
            if (waiting) recordWaiting(row, false);
            if (correction) {
                if (sendDone && copies.restoreUnsent(workspaceId, id) > 0)
                    copies.withholdPlanned(workspaceId, id, reason.name());
            } else {
                // The copies still name the removed mark, and the row takes its reason from them. While another
                // mark holds a copy, all keep that reason, so the last removal restores them together.
                if (copies.incorrectCopyIds(workspaceId, id).isEmpty()) copies.restoreUnsent(workspaceId, id);
                policy.withhold(row, reason);
            }
            return;
        }

        if (correction) {
            if (target.isEmpty()) {
                if (!waiting) defer(row, true);
            } else {
                if (waiting) recordWaiting(row, false);
                copies.requestRestore(workspaceId, id);
                // Another send ends first, and its end restores the copies that never reached the provider.
                if (!sendDone) return;
                boolean superseded = sendQueue.superseded(row);
                if (superseded) policy.replaceUnsent(row);
                boolean restoredUnsent = !superseded && copies.restoreUnsent(workspaceId, id) > 0;
                // Settlement restores posted siblings after the send of any copy that never reached the provider.
                sendQueue.queueForMarkRestoration(
                        row, restoredUnsent ? FeedbackSendAction.POST : FeedbackSendAction.RETRACT, target.get(), null);
            }
            return;
        }

        if (target.isEmpty()) {
            if (!waiting) defer(row, false);
            return;
        }
        if (waiting) recordWaiting(row, false);
        copies.restoreUnsent(workspaceId, id);
        outcomes.update(row, FeedbackState.READY, null, row.getDeliveredAt());
        sendQueue.queueForMarkRestoration(
                row,
                FeedbackSendAction.POST,
                target.get(),
                sendDone ? null : send.orElseThrow().getExpiresAt());
    }

    /**
     * The policy is checked each time that the page is read or a conversation claims the feedback. So what refuses it
     * now only hides it, as it hides feedback that never had a mark, and the order in which a mark and a refusal end
     * does not matter.
     */
    private void restorePrivate(Feedback row) {
        long workspaceId = row.getWorkspaceId();
        UUID id = row.getId();
        if (row.getState() != FeedbackState.WITHHELD
                || row.getStopReason() != FeedbackStopReason.RESULT_MARKED_INCORRECT
                || basis.isIncorrect(workspaceId, id)) return;
        copies.restoreUnsent(workspaceId, id);
        outcomes.update(row, FeedbackState.READY, null, row.getDeliveredAt());
    }

    /** Brings the restored copies of feedback that no mark withheld as a whole to where its other copies are. */
    private void joinOtherCopies(Feedback row, Optional<FeedbackSend> waitingSend) {
        long workspaceId = row.getWorkspaceId();
        UUID id = row.getId();
        if (waitingSend.isEmpty() || row.getState() == FeedbackState.WITHHELD) {
            if (copies.restoreUnsent(workspaceId, id) == 0) return;
            var reason = row.getStopReason();
            if (row.getState() == FeedbackState.WITHHELD)
                copies.withholdPlanned(workspaceId, id, reason == null ? null : reason.name());
            // No send comes for these copies, so they end as the others did. An open write returned before this.
            else if (row.getState() == FeedbackState.FAILED || row.getState() == FeedbackState.UNCONFIRMED)
                copies.failUnstarted(workspaceId, id, false);
            return;
        }
        // Without its work, the send cannot be queued again. It then posts the other copies, and its end decides. A
        // send that newer feedback superseded must not take the lane back, and its end replaces this feedback.
        var target = sendQueue.workTarget(row);
        if (target.isPresent() && !sendQueue.superseded(row) && copies.restoreUnsent(workspaceId, id) > 0)
            sendQueue.queueForMarkRestoration(
                    row,
                    FeedbackSendAction.POST,
                    target.get(),
                    waitingSend.get().getExpiresAt());
    }

    /** Keeps the mark removal until {@link #reconsider} finds the work readable. */
    private void defer(Feedback row, boolean correction) {
        if (!correction) {
            sendQueue.queue(row, FeedbackSendAction.POST, FeedbackSendState.DONE);
            outcomes.update(row, FeedbackState.WITHHELD, FeedbackStopReason.ITEM_NOT_VISIBLE, row.getDeliveredAt());
        }
        recordWaiting(row, true);
    }

    private static boolean canRestoreUnsent(Feedback row, List<FeedbackCopy> children, boolean waiting) {
        return row.getState() == FeedbackState.WITHHELD
                && (row.getStopReason() == FeedbackStopReason.RESULT_MARKED_INCORRECT
                        || (waiting && row.getStopReason() == FeedbackStopReason.ITEM_NOT_VISIBLE))
                && children.stream()
                        .allMatch(copy -> copy.getPostedAt() == null
                                && copy.getExternalRef() == null
                                && copy.getWriteStartedAt() == null);
    }

    private static boolean waitingForWork(Feedback row) {
        return row.getComposition().path(AWAITING_WORK).asBoolean();
    }

    private void recordWaiting(Feedback row, boolean waiting) {
        var composition = (ObjectNode) row.getComposition().deepCopy();
        if (waiting) composition.put(AWAITING_WORK, true);
        else composition.remove(AWAITING_WORK);
        feedback.updateComposition(row.getWorkspaceId(), row.getId(), composition);
        row.setComposition(composition);
    }
}
