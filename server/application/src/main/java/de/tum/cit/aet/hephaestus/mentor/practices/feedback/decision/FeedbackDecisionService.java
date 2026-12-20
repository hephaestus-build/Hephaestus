package de.tum.cit.aet.hephaestus.mentor.practices.feedback.decision;

import de.tum.cit.aet.hephaestus.core.exception.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.core.exception.InvalidInputException;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.delivery.practices.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.delivery.practices.spi.FeedbackDecisionAction;
import de.tum.cit.aet.hephaestus.delivery.practices.spi.FeedbackDecisionInput;
import de.tum.cit.aet.hephaestus.delivery.practices.spi.FeedbackDecisionReason;
import de.tum.cit.aet.hephaestus.delivery.practices.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.delivery.practices.spi.FeedbackSendState;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.FeedbackCopyRepository;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.FeedbackGate;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.FeedbackSendQueue;
import de.tum.cit.aet.hephaestus.mentor.practices.spi.FeedbackCheckStage;
import de.tum.cit.aet.hephaestus.mentor.practices.spi.FeedbackDecisionOutcome;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.workspaces.practices.spi.FeedbackDestination;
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
        var send = sendQueue.current(workspaceId, feedbackId);
        var lockedCopies = copies.lockByFeedbackId(workspaceId, feedbackId);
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
        if (action == FeedbackDecisionAction.RESTORE && feedback.getDestination() == FeedbackDestination.ON_WORK)
            copies.requestRestore(workspaceId, feedbackId);
        if ((action == FeedbackDecisionAction.WITHDRAW || action == FeedbackDecisionAction.RESTORE)
                && feedback.getDestination() == FeedbackDestination.ON_WORK
                && send.map(row -> row.getState() == FeedbackSendState.DONE).orElse(true)) {
            if (lockedCopies.stream()
                    .anyMatch(copy -> copy.getState() == FeedbackCopyState.POSTED
                            || copy.getState() == FeedbackCopyState.RETRACTED)) {
                sendQueue.queue(feedback, FeedbackSendAction.RETRACT, FeedbackSendState.PENDING);
            } else if (action == FeedbackDecisionAction.RESTORE
                    && feedback.getState() == FeedbackState.READY
                    && !lockedCopies.isEmpty()
                    && lockedCopies.stream()
                            .allMatch(copy -> copy.getState() == FeedbackCopyState.PLANNED
                                    && copy.getWriteStartedAt() == null
                                    && copy.getPostedAt() == null
                                    && copy.getExternalRef() == null)) {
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
