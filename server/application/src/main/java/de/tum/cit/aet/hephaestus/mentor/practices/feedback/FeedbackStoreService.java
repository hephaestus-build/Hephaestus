package de.tum.cit.aet.hephaestus.mentor.practices.feedback;

import de.tum.cit.aet.hephaestus.core.EvaluationObservations;
import de.tum.cit.aet.hephaestus.core.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.core.exception.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.delivery.practices.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.delivery.practices.spi.FeedbackDecisionInput;
import de.tum.cit.aet.hephaestus.delivery.practices.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.delivery.practices.spi.FeedbackSendState;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.decision.FeedbackDecisionService;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.delivery.FeedbackCompositionContextService;
import de.tum.cit.aet.hephaestus.mentor.practices.spi.FeedbackCheck;
import de.tum.cit.aet.hephaestus.mentor.practices.spi.FeedbackCheckStage;
import de.tum.cit.aet.hephaestus.mentor.practices.spi.FeedbackCompositionContext;
import de.tum.cit.aet.hephaestus.mentor.practices.spi.FeedbackDecisionOutcome;
import de.tum.cit.aet.hephaestus.mentor.practices.spi.FeedbackDraft;
import de.tum.cit.aet.hephaestus.mentor.practices.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.mentor.practices.spi.FeedbackStore;
import de.tum.cit.aet.hephaestus.mentor.practices.spi.PreparedPackage;
import de.tum.cit.aet.hephaestus.mentor.practices.spi.PrivateFeedbackProgress;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.FeedbackResolution;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.FeedbackUsefulness;
import de.tum.cit.aet.hephaestus.workspaces.practices.spi.FeedbackDestination;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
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
public class FeedbackStoreService implements FeedbackStore {
    private @Nullable EvaluationObservations evaluation;

    @Autowired(required = false)
    public void setEvaluationObservations(EvaluationObservations observer) {
        evaluation = observer;
    }

    private final FeedbackRepository feedback;
    private final FeedbackOutcomes outcomes;
    private final FeedbackCopyRepository copies;
    private final FeedbackDecisionService decisions;
    private final FeedbackResponseService responses;
    private final FeedbackVisibilityService visibility;
    private final FeedbackCompositionContextService composition;
    private final FeedbackSendQueue sendQueue;
    private final FeedbackDeliveryPolicy policy;
    private final FeedbackPreparationStore prepared;
    private final WorkCopyGenerationRepository generations;

    @Override
    @Transactional(readOnly = true)
    public FeedbackCompositionContext compositionContext(
            long workspaceId, UUID reviewId, List<UUID> admittedResultIds) {
        return composition.read(workspaceId, reviewId, admittedResultIds);
    }

    @Override
    @Transactional(readOnly = true)
    public FeedbackCompositionContext compositionContext(
            long workspaceId,
            UUID reviewId,
            List<UUID> admittedResultIds,
            Set<UUID> answeredResultIds,
            Instant answerAsOf) {
        return composition.read(workspaceId, reviewId, admittedResultIds, answeredResultIds, answerAsOf);
    }

    @Override
    @Transactional(readOnly = true)
    public PrivateFeedbackProgress privateProgress(
            long workspaceId, UUID reviewId, long developerId, Collection<UUID> admittedResultIds) {
        return prepared.privateProgress(workspaceId, reviewId, developerId, admittedResultIds);
    }

    public PreparedPackage prepareAll(long workspaceId, UUID reviewId, List<FeedbackDraft> drafts) {
        return prepared.prepareAll(workspaceId, reviewId, drafts, null);
    }

    @Override
    public PreparedPackage prepareAll(
            long workspaceId, UUID reviewId, List<FeedbackDraft> drafts, @Nullable PageAnswerWindow window) {
        return prepared.prepareAll(workspaceId, reviewId, drafts, window);
    }

    @Override
    @Transactional(readOnly = true)
    public void checkPackage(
            long workspaceId, UUID reviewId, List<FeedbackDraft> drafts, @Nullable PageAnswerWindow window) {
        prepared.checkPackage(workspaceId, reviewId, drafts, window);
    }

    @Override
    public FeedbackDecisionOutcome decide(
            long workspaceId, UUID feedbackId, long actorId, FeedbackDecisionInput input) {
        return decisions.decide(workspaceId, feedbackId, actorId, input);
    }

    @Override
    public void respond(
            long workspaceId,
            UUID feedbackId,
            long developerId,
            @Nullable FeedbackResolution resolution,
            @Nullable FeedbackUsefulness usefulness,
            @Nullable String comment) {
        responses.respond(workspaceId, feedbackId, developerId, resolution, usefulness, comment);
    }

    @Override
    public void retry(long workspaceId, UUID feedbackId, long actorId) {
        if (actorId <= 0) throw new IllegalArgumentException("A retry requires an authenticated account.");
        var row = lock(workspaceId, feedbackId);
        var send = sendQueue.current(workspaceId, feedbackId);
        var children = copies.lockByFeedbackId(workspaceId, feedbackId);
        if (row.getDestination() == FeedbackDestination.ON_WORK && visibility.withdrawn(workspaceId, feedbackId)) {
            retryWithdrawal(row, send, children);
            return;
        }
        if (row.getDestination() != FeedbackDestination.ON_WORK
                || (row.getState() != FeedbackState.FAILED && row.getState() != FeedbackState.DELIVERED)
                || send.filter(s -> s.getState() != FeedbackSendState.DONE).isPresent()
                || children.stream()
                        .anyMatch(c -> c.getState() == FeedbackCopyState.WRITE_STARTED
                                || (c.getState() == FeedbackCopyState.FAILED
                                        && c.getWriteStartedAt() != null
                                        && c.getReadback() != FeedbackCopyReadback.ABSENT)))
            throw conflict("This feedback cannot be retried safely.");
        var check = check(row);
        if (!check.allowed()) throw conflict("Current delivery policy does not permit this retry.");
        if (copies.retryAbsent(workspaceId, feedbackId) == 0) throw conflict("No absent copy can be retried.");
        boolean exposed = row.getDeliveredAt() != null;
        outcomes.update(
                row,
                exposed ? FeedbackState.UNCONFIRMED : FeedbackState.READY,
                exposed ? FeedbackStopReason.DELIVERY_UNCONFIRMED : null,
                row.getDeliveredAt());
        sendQueue.queue(row, FeedbackSendAction.POST, FeedbackSendState.PENDING);
    }

    /**
     * Posts the composed words of a copy that missed its deadline, unchanged, on its person's confirmation (ADR 0122
     * decision 9). The confirmation takes the place of the seal: the first write starts by {@code deadline}, or the
     * send's end withholds the copy again. The delivery policy refuses it before anything is queued, and the first
     * write checks it again, as for any send.
     *
     * @return whether the post was queued: false when the policy refuses it, or when newer queued feedback has taken a
     *     later generation of the copy's lane; on a refusal nothing is queued
     */
    public boolean postExact(Feedback row, Instant deadline) {
        if (!check(row).allowed()) return false;
        // A newer review's send that takes the copy lane's next generation holds the lane until it commits, so the card
        // read before cannot see its copies. Waiting for the lane lets this read see them (G26).
        var lanes = new TreeSet<String>();
        for (var copy : copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(row.getWorkspaceId(), row.getId())) {
            String marker = copy.getWriteMarker();
            if (marker == null) continue;
            String lane = DeliveryKeys.workMarkerOf(marker)
                    .map(DeliveryKeys.WorkMarker::lane)
                    .orElse(null);
            if (lane != null) lanes.add(lane);
        }
        lanes.forEach(lane -> generations.lockLane(row.getWorkspaceId(), lane));
        if (feedback.findSuperseding(row.getWorkspaceId(), row.getId(), row.getDeveloperId())
                .isPresent()) return false;
        copies.planMissed(row.getWorkspaceId(), row.getId());
        outcomes.update(row, FeedbackState.READY, null, row.getDeliveredAt());
        sendQueue.queueBySeal(row, deadline);
        return true;
    }

    public void recheck(long workspaceId, UUID feedbackId, long actorId) {
        if (actorId <= 0) throw new IllegalArgumentException("A recheck requires an authenticated account.");
        sendQueue.recheck(lock(workspaceId, feedbackId));
    }

    /**
     * Runs the recorded withdrawal's correction again after it stopped with a posted copy whose removal the provider
     * did not acknowledge. It records no decision and keeps the copies' receipts. The copies decide: the withdrawal's own
     * send may be gone, because the outbox keeps an ended send for 30 days.
     */
    private void retryWithdrawal(Feedback row, Optional<FeedbackSend> send, List<FeedbackCopy> children) {
        if (send.filter(s -> s.getState() != FeedbackSendState.DONE).isPresent())
            throw conflict("The withdrawal is still in progress.");
        if (children.stream()
                .noneMatch(c -> c.getState() == FeedbackCopyState.POSTED
                        && c.getExternalRef() != null
                        && c.getReadback() == FeedbackCopyReadback.TRANSIENT))
            throw conflict("No withdrawn copy can be retried.");
        sendQueue.queue(row, FeedbackSendAction.RETRACT, FeedbackSendState.PENDING);
    }

    public FeedbackCheck check(Feedback row) {
        return policy.check(row, FeedbackCheckStage.EGRESS);
    }

    /** Records the developer's first read of ready practice-page feedback, which delivers it. */
    public boolean recordFirstRead(Feedback row, long developerId, Instant readAt) {
        return outcomes.firstRead(row, developerId, readAt);
    }

    /** {@link #check} for the pieces of one workspace, keyed by feedback id. */
    public Map<UUID, FeedbackCheck> checkAll(long workspaceId, List<Feedback> rows) {
        return policy.checkAll(workspaceId, rows, FeedbackCheckStage.EGRESS);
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

    private static ResponseStatusException conflict(String detail) {
        return new ResponseStatusException(HttpStatus.CONFLICT, detail);
    }
}
