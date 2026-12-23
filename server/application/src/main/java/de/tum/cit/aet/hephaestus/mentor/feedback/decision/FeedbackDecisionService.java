package de.tum.cit.aet.hephaestus.mentor.feedback.decision;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackDecisionAction;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackDecisionInput;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackDecisionReason;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendState;
import de.tum.cit.aet.hephaestus.mentor.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopyRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackDeliveryPolicy;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackGate;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackMarkListener;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackSendQueue;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheckStage;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackDecisionOutcome;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackDestination;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@RequiredArgsConstructor
@ConditionalOnServerRole
public class FeedbackDecisionService {

    private final FeedbackRepository feedbackRepository;
    private final FeedbackDecisionRepository decisions;
    private final FeedbackCopyRepository copies;
    private final Clock clock;
    private final FeedbackGate gate;
    private final PersonDataWriteFence privacy;
    private final FeedbackSendQueue sendQueue;
    private final FeedbackMarkListener marks;
    private final FeedbackDeliveryPolicy policy;

    /**
     * Records a withdrawal or a restoration. Approve first ended, so an approval or a rejection is refused: the stored
     * ones stay as history.
     */
    @Transactional
    public FeedbackDecisionOutcome decide(
            long workspaceId, UUID feedbackId, long actorAccountId, FeedbackDecisionInput request) {
        var action = request.action();
        var reason = request.reason();
        var note = request.note();
        if (actorAccountId <= 0) throw new InvalidInputException("A decision requires an authenticated account.");
        validate(action, reason, note);
        if (!privacy.holdForAccountWrite(actorAccountId)) {
            throw conflict("Your account cannot record feedback decisions.");
        }
        Feedback feedback = feedbackRepository
                .lockByIdAndWorkspaceId(feedbackId, workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("Feedback", feedbackId.toString()));
        if (feedback.getDestination() == FeedbackDestination.ON_WORK && feedback.getState() == FeedbackState.REPLACED)
            throw conflict("A newer revision owns this copy. Open that revision to change its delivery.");
        Instant now = clock.instant();
        if (action == FeedbackDecisionAction.RESTORE
                && feedback.getDestination() != FeedbackDestination.ON_WORK
                && !gate.evaluate(feedback, FeedbackCheckStage.EGRESS).allowed()) {
            throw conflict("Current delivery policy does not permit restoration.");
        }
        FeedbackDecision decision = decisions.save(FeedbackDecision.builder()
                .id(UUID.randomUUID())
                .workspaceId(workspaceId)
                .feedbackId(feedbackId)
                .action(action)
                .actorAccountId(actorAccountId)
                .reason(reason == null ? null : reason.name())
                .note(note)
                .decidedAt(now)
                .build());
        if (action == FeedbackDecisionAction.RESTORE) {
            if (feedback.getDestination() == FeedbackDestination.ON_WORK)
                copies.requestRestore(workspaceId, feedbackId);
            marks.restoreUnmarked(workspaceId, feedbackId);
            feedback = feedbackRepository
                    .lockByIdAndWorkspaceId(feedbackId, workspaceId)
                    .orElseThrow(() -> new EntityNotFoundException("Feedback", feedbackId.toString()));
        }
        var send = sendQueue.current(workspaceId, feedbackId);
        var lockedCopies = copies.lockByFeedbackId(workspaceId, feedbackId);
        if ((action == FeedbackDecisionAction.WITHDRAW || action == FeedbackDecisionAction.RESTORE)
                && feedback.getDestination() == FeedbackDestination.ON_WORK
                && send.map(row -> row.getState() == FeedbackSendState.DONE).orElse(true)) {
            if (lockedCopies.stream()
                    .anyMatch(copy -> copy.getState() == FeedbackCopyState.POSTED
                            || copy.getState() == FeedbackCopyState.RETRACTED)) {
                sendQueue.queue(feedback, FeedbackSendAction.RETRACT, FeedbackSendState.PENDING);
            } else if (action == FeedbackDecisionAction.RESTORE
                    && feedback.getState() == FeedbackState.READY
                    && lockedCopies.stream().anyMatch(copy -> copy.getState() == FeedbackCopyState.PLANNED)
                    && lockedCopies.stream()
                            // A mark can withhold some of the copies. The others are posted without them.
                            .allMatch(copy -> (copy.getState() == FeedbackCopyState.PLANNED
                                            || copy.getState() == FeedbackCopyState.WITHHELD)
                                    && copy.getWriteStartedAt() == null
                                    && copy.getPostedAt() == null
                                    && copy.getExternalRef() == null)) {
                if (sendQueue.superseded(feedback)) {
                    policy.replaceUnsent(feedback);
                    return new FeedbackDecisionOutcome(decision.getId(), FeedbackState.REPLACED);
                }
                sendQueue.queue(feedback, FeedbackSendAction.POST, FeedbackSendState.PENDING);
            }
        }
        return new FeedbackDecisionOutcome(decision.getId(), feedback.getState());
    }

    private static void validate(
            FeedbackDecisionAction action, @Nullable FeedbackDecisionReason reason, @Nullable String note) {
        if (action == FeedbackDecisionAction.APPROVE || action == FeedbackDecisionAction.REJECT) {
            throw new InvalidInputException("Approve first has ended. Withdraw or restore the feedback instead.");
        }
        if (note != null && note.length() > 500) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Keep your note within 500 characters.");
        }
        if (action == FeedbackDecisionAction.WITHDRAW && reason == null && (note == null || note.isBlank())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Add a reason or a note for this decision.");
        }
        if (action == FeedbackDecisionAction.RESTORE && (note == null || note.isBlank())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Add a note to explain the restoration.");
        }
    }

    private static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }
}
