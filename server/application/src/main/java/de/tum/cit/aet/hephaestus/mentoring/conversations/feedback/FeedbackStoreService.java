package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackSendState;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.testmode.EvaluationObservations;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackResolution;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackUsefulness;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Transactional
@RequiredArgsConstructor
@ConditionalOnServerRole
public class FeedbackStoreService {
    private @Nullable EvaluationObservations evaluation;

    @Autowired(required = false)
    public void setEvaluationObservations(EvaluationObservations observer) {
        evaluation = observer;
    }

    private final FeedbackRepository feedback;
    private final FeedbackCopyRepository copies;
    private final MarkedComments markedComments;
    private final FeedbackResponseService responses;
    private final FeedbackVisibilityService visibility;
    private final FeedbackSendQueue sendQueue;
    private final FeedbackDeliveryPolicy policy;
    private final AuditLog audit;

    public void respond(
            long workspaceId,
            UUID feedbackId,
            long developerId,
            @Nullable FeedbackResolution resolution,
            @Nullable FeedbackUsefulness usefulness,
            @Nullable String comment) {
        responses.respond(workspaceId, feedbackId, developerId, resolution, usefulness, comment);
    }

    /**
     * Tries to take comments back again: those of withdrawn feedback, or those that rest on a result marked as
     * incorrect. Feedback that was never posted is not sent again.
     */
    public void retry(long workspaceId, UUID feedbackId, long actorId) {
        if (actorId <= 0) throw new IllegalArgumentException("A retry requires an authenticated account.");
        var row = lock(workspaceId, feedbackId);
        var send = sendQueue.current(workspaceId, feedbackId);
        var children = copies.lockByFeedbackId(workspaceId, feedbackId);
        if (row.getDestination() == FeedbackDestination.ON_WORK && visibility.withdrawn(workspaceId, feedbackId)) {
            retryWithdrawal(row, send, children);
            return;
        }
        var marked = markedComments.onWork(row, children, markedComments.of(row));
        if (row.getDestination() == FeedbackDestination.ON_WORK && !marked.isEmpty()) {
            // Accepted also while a send runs. When that send ends, a comment that is still posted gets another try.
            // A comment whose restore was not confirmed gets one only if the developer asked for its removal.
            // Otherwise it needs a later retry.
            copies.askCorrectionAgain(workspaceId, feedbackId, marked);
            if (send.filter(s -> s.getState() != FeedbackSendState.DONE).isEmpty()) sendQueue.queueMarkRemoval(row);
            return;
        }
        throw notRetryable();
    }

    /** One answer for each reason, because the feedback detail does not show a removal that the developer asked for. */
    private static ResponseStatusException notRetryable() {
        return conflict("This feedback cannot be retried.");
    }

    public void recheck(long workspaceId, UUID feedbackId, long actorId) {
        if (actorId <= 0) throw new IllegalArgumentException("A recheck requires an authenticated account.");
        audit.record(sendQueue.recheck(lock(workspaceId, feedbackId)));
    }

    /**
     * Runs the recorded withdrawal's correction again after it stopped with a posted copy whose removal can still
     * succeed ({@link FeedbackCopy#removalRetryable}). It records no decision and keeps the copies' receipts. The
     * copies decide: the withdrawal's own send may be gone, because the outbox keeps an ended send for 30 days.
     */
    private void retryWithdrawal(Feedback row, Optional<FeedbackSend> send, List<FeedbackCopy> children) {
        if (send.filter(s -> s.getState() != FeedbackSendState.DONE).isPresent())
            throw conflict("The withdrawal is still in progress.");
        if (children.stream().noneMatch(FeedbackCopy::removalRetryable))
            throw conflict("No withdrawn copy can be retried.");
        sendQueue.queue(row, FeedbackSendAction.RETRACT, FeedbackSendState.PENDING);
    }

    public Feedback lock(long workspaceId, UUID id) {
        return feedback.lockByIdAndWorkspaceId(id, workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("Feedback", id.toString()));
    }

    public void withhold(Feedback row, FeedbackStopReason reason) {
        if (evaluation != null)
            evaluation.record(new EvaluationObservations.Silence(row.getWorkspaceId(), row.getId(), reason));
        policy.withhold(row, reason);
    }

    public void replaceUnsent(Feedback row) {
        policy.replaceUnsent(row);
    }

    private static ResponseStatusException conflict(String detail) {
        return new ResponseStatusException(HttpStatus.CONFLICT, detail);
    }
}
