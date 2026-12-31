package de.tum.cit.aet.hephaestus.mentoring.feedback;

import de.tum.cit.aet.hephaestus.actions.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.actions.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.actions.spi.FeedbackSendState;
import de.tum.cit.aet.hephaestus.mentoring.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultMarkChanged;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultMarkKind;
import java.util.Comparator;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
@RequiredArgsConstructor
@ConditionalOnServerRole
public class FeedbackMarkListener {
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
            if (!mark.removed()) withholdIncorrect(row);
            else if (row.getDestination() != FeedbackDestination.ON_WORK
                    && !visibility.withdrawn(row.getWorkspaceId(), row.getId())) restorePrivate(row);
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
                                        || ((c.getState() == FeedbackCopyState.POSTED || c.restoreUnconfirmed())
                                                && !c.deletedOnWork())))) {
            var send = sendQueue.current(workspaceId, id);
            if (send.isEmpty() || send.get().getState() == FeedbackSendState.DONE)
                sendQueue.queue(row, FeedbackSendAction.RETRACT, FeedbackSendState.PENDING);
        }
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
}
