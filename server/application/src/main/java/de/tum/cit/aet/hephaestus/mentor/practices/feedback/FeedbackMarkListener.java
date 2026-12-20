package de.tum.cit.aet.hephaestus.mentor.practices.feedback;

import de.tum.cit.aet.hephaestus.core.exception.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.delivery.practices.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.delivery.practices.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.delivery.practices.spi.FeedbackSendState;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.decision.FeedbackDecisionRepository;
import de.tum.cit.aet.hephaestus.mentor.practices.spi.FeedbackCheckStage;
import de.tum.cit.aet.hephaestus.mentor.practices.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ResultMarkChanged;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ResultMarkKind;
import de.tum.cit.aet.hephaestus.workspaces.practices.spi.FeedbackDestination;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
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
    private final FeedbackDecisionRepository decisionHistory;
    private final FeedbackVisibilityService visibility;
    private final FeedbackSendQueue sendQueue;
    private final FeedbackDeliveryPolicy policy;

    @EventListener
    public void marked(ResultMarkChanged mark) {
        if (mark.kind() != ResultMarkKind.INCORRECT) return;
        var ids = basis.findByWorkspaceIdAndResultId(mark.workspaceId(), mark.resultId()).stream()
                .map(FeedbackBasis::getFeedbackId)
                .distinct()
                .sorted(Comparator.comparing(UUID::toString))
                .toList();
        for (UUID id : ids) {
            var row = feedback.lockByIdAndWorkspaceId(id, mark.workspaceId())
                    .orElseThrow(() -> new EntityNotFoundException("Feedback", id.toString()));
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
        if (onWork
                && children.stream()
                        .anyMatch(c -> c.getState() == FeedbackCopyState.POSTED && incorrect.contains(c.getId()))) {
            var send = sendQueue.current(workspaceId, id);
            if (send.isEmpty() || send.get().getState() == FeedbackSendState.DONE)
                sendQueue.queue(row, FeedbackSendAction.RETRACT, FeedbackSendState.PENDING);
        } else if ((!onWork || basis.isIncorrect(workspaceId, id))
                && children.stream().noneMatch(c -> c.getState() == FeedbackCopyState.WRITE_STARTED)) {
            policy.withhold(row, FeedbackStopReason.RESULT_MARKED_INCORRECT);
        }
    }

    /** Rechecks only a mark removal that explicitly waited for its work to become visible. */
    public void reconsider(long workspaceId, UUID id) {
        var row = feedback.lockByIdAndWorkspaceId(id, workspaceId).orElse(null);
        if (row != null && waitingForWork(row)) restore(row);
    }

    private void restore(Feedback row) {
        long workspaceId = row.getWorkspaceId();
        UUID id = row.getId();
        boolean waiting = waitingForWork(row);
        if (visibility.withdrawn(workspaceId, id)
                || row.getState() == FeedbackState.REPLACED
                || row.getState() == FeedbackState.REJECTED) {
            if (waiting) recordWaiting(row, false);
            return;
        }

        boolean onWork = row.getDestination() == FeedbackDestination.ON_WORK;
        var children = copies.lockByFeedbackId(workspaceId, id);
        boolean correction = onWork
                && children.stream()
                        .anyMatch(copy -> copy.getState() == FeedbackCopyState.POSTED
                                || copy.getState() == FeedbackCopyState.RETRACTED);
        if (!correction && !canRestoreUnsent(row, children, waiting)) {
            if (waiting) recordWaiting(row, false);
            return;
        }

        var target = onWork ? sendQueue.workTarget(row) : Optional.<String>empty();
        if (waiting && target.isEmpty()) return;
        var send = onWork ? sendQueue.current(workspaceId, id) : Optional.<FeedbackSend>empty();
        if (waiting && send.filter(s -> s.getState() != FeedbackSendState.DONE).isPresent()) return;
        var check = policy.check(row, FeedbackCheckStage.EGRESS);
        if (!check.allowed()) {
            if (onWork && check.reason() == FeedbackStopReason.ITEM_NOT_VISIBLE) {
                if (!waiting) defer(row, correction);
            } else {
                if (waiting) recordWaiting(row, false);
                if (!correction) policy.withhold(row, Objects.requireNonNull(check.reason()));
            }
            return;
        }

        if (correction) {
            if (target.isEmpty()) {
                if (!waiting) defer(row, true);
            } else {
                if (waiting) recordWaiting(row, false);
                copies.requestRestore(workspaceId, id);
                boolean restoredUnsent = copies.restoreUnsent(workspaceId, id) > 0;
                if (send.isEmpty() || send.get().getState() == FeedbackSendState.DONE)
                    // Settlement restores posted siblings after the send of any copy that never reached the provider.
                    sendQueue.queueForMarkRestoration(
                            row, restoredUnsent ? FeedbackSendAction.POST : FeedbackSendAction.RETRACT, target.get());
            }
            return;
        }

        FeedbackState state = policy.restoredState(decisionHistory.findLatestApproval(workspaceId, id));
        if (state == FeedbackState.READY && onWork && target.isEmpty()) {
            if (!waiting) defer(row, false);
            return;
        }
        if (waiting) recordWaiting(row, false);
        copies.restoreUnsent(workspaceId, id);
        outcomes.update(row, state, null, row.getDeliveredAt());
        if (state == FeedbackState.READY && onWork)
            sendQueue.queueForMarkRestoration(row, FeedbackSendAction.POST, target.orElseThrow());
    }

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
                                && copy.getConversationTurnId() == null
                                && copy.getState() != FeedbackCopyState.WRITE_STARTED
                                && (copy.getWriteStartedAt() == null
                                        || (row.getDestination() == FeedbackDestination.ON_WORK
                                                && copy.getReadback() == FeedbackCopyReadback.ABSENT)));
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
