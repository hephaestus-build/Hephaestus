package de.tum.cit.aet.hephaestus.mentor.practices.feedback.command;

import static de.tum.cit.aet.hephaestus.mentor.practices.feedback.command.CardCommandRejectedException.Reason.NOT_ALLOWED_NOW;
import static de.tum.cit.aet.hephaestus.mentor.practices.feedback.command.CardCommandRejectedException.Reason.NOT_YET_AVAILABLE;
import static de.tum.cit.aet.hephaestus.mentor.practices.feedback.command.CardCommandRejectedException.Reason.OPERATION_ID_REUSED;
import static de.tum.cit.aet.hephaestus.mentor.practices.feedback.command.CardCommandRejectedException.Reason.PERSON_ERASED;
import static de.tum.cit.aet.hephaestus.mentor.practices.feedback.command.CardCommandRejectedException.Reason.STALE_REVISION;

import de.tum.cit.aet.hephaestus.core.exception.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.delivery.practices.spi.FeedbackDecisionAction;
import de.tum.cit.aet.hephaestus.delivery.practices.spi.FeedbackDecisionInput;
import de.tum.cit.aet.hephaestus.delivery.practices.spi.OnWorkCopyDeadline;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.FeedbackCardService;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.FeedbackStoreService;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.decision.FeedbackDecisionService;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.dto.CardCommandDTO;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.dto.FeedbackCardDTO;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.dto.FeedbackCardDTO.CardProblemDTO;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * The commands that a person confirms on the card of their practice feedback (CARD-COMMANDS §§ 4 to 6). A command that
 * the card refuses writes nothing. A confirmed command stays open until the send it queued ends
 * ({@link CardCommandSettlement}).
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class CardCommandService {

    /** The note of the person's withdrawal decision; a withdrawal needs a reason or a note. */
    static final String WITHDRAW_NOTE = "Withdrawn from the practice page.";

    /** The note of the person's restore decision; a restore needs a note. */
    static final String RESTORE_NOTE = "Posted again from the practice page.";

    private final FeedbackCardService cards;
    private final FeedbackRepository feedback;
    private final FeedbackDecisionService decisions;
    private final FeedbackStoreService store;
    private final CardCommandRepository commands;
    private final PersonDataWriteFence privacy;
    private final Clock clock;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    @Transactional
    public CardCommandDTO send(long workspaceId, UUID feedbackId, CardCommandRequest request) {
        if (request.command().namesProblem() != (request.problemId() != null))
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    request.command().namesProblem()
                            ? "Name the problem of this command."
                            : "This command names no problem.");
        var first = cards.read(workspaceId, feedbackId);
        var problemId = request.problemId();
        if (problemId != null
                && problems(first.card()).stream().noneMatch(p -> p.problemId().equals(problemId)))
            throw unknown(feedbackId);
        // The feedback lock orders this command after any other command, decision or send that ends on the copy.
        var row = first.row();
        if (row != null) {
            feedback.lockByIdAndWorkspaceId(row.getId(), workspaceId);
            // The lock does not reload what the first read loaded; the read after the lock reads the rows afresh.
            Objects.requireNonNull(entityManager).clear();
        }
        var stored = commands.findById(request.operationId());
        if (stored.isPresent()) {
            // Every card of the copy shows its open command, so a repeat from any of them returns it.
            var command = stored.get();
            if (row != null
                    && command.getWorkspaceId() == workspaceId
                    && command.getCopyFeedbackId().equals(row.getId())
                    && command.getCommand() == request.command()) return CardCommandDTO.of(command);
            throw new CardCommandRejectedException(OPERATION_ID_REUSED);
        }
        if (!privacy.holdForAccountWrite(first.developerId())) throw new CardCommandRejectedException(PERSON_ERASED);
        if (request.command().needsComposer()) throw new CardCommandRejectedException(NOT_YET_AVAILABLE);
        var read = row == null ? first : cards.read(workspaceId, feedbackId);
        if (!read.card().revision().equals(request.revision())) throw new CardCommandRejectedException(STALE_REVISION);
        if (!read.card().allowedCommands().contains(request.command()))
            throw new CardCommandRejectedException(NOT_ALLOWED_NOW);
        var copy = Objects.requireNonNull(read.row(), "A card that allows a command reads a copy.");
        // The column keeps microseconds, so the first answer equals every later read.
        Instant confirmedAt = clock.instant().truncatedTo(ChronoUnit.MICROS);
        // The card allows each command from one state only, so the state says what the command does (§ 4.3).
        switch (read.card()) {
            case FeedbackCardDTO.Posted _ -> decide(copy, read.developerId(), FeedbackDecisionAction.WITHDRAW);
            // The person's own withdrawal takes main's restore path, with no deadline (G15).
            case FeedbackCardDTO.Withdrawn _ -> decide(copy, read.developerId(), FeedbackDecisionAction.RESTORE);
            case FeedbackCardDTO.DeadlinePassed _ -> {
                // A refused post records only its check, and the rollback of the rejection undoes it.
                if (!store.postExact(copy, confirmedAt.plus(OnWorkCopyDeadline.AFTER_SEAL)))
                    throw new CardCommandRejectedException(NOT_ALLOWED_NOW);
            }
            default ->
                throw new IllegalStateException("No command from " + read.card().copyState());
        }
        var command = CardCommand.builder()
                .operationId(request.operationId())
                .workspaceId(workspaceId)
                .feedbackId(feedbackId)
                .copyFeedbackId(copy.getId())
                .command(request.command())
                .state(CardCommandState.PENDING)
                .confirmedAt(confirmedAt)
                .build();
        // Nothing stored: the ID came first from a request on another copy, and the rollback undoes the decision.
        if (commands.insertPending(
                        command.getOperationId(),
                        workspaceId,
                        feedbackId,
                        copy.getId(),
                        command.getCommand().name(),
                        command.getConfirmedAt())
                == 0) throw new CardCommandRejectedException(OPERATION_ID_REUSED);
        return CardCommandDTO.of(command);
    }

    /**
     * A command confirmed on this card, or on the copy that this card reads, with the card's uniform not-found answer.
     * The card that confirmed it still reads it after an edit replaces its copy.
     */
    @Transactional(readOnly = true)
    public CardCommandDTO command(long workspaceId, UUID feedbackId, UUID operationId) {
        var row = cards.read(workspaceId, feedbackId).row();
        return commands.findById(operationId)
                .filter(command -> command.getWorkspaceId() == workspaceId
                        && (command.getFeedbackId().equals(feedbackId)
                                || (row != null && command.getCopyFeedbackId().equals(row.getId()))))
                .map(CardCommandDTO::of)
                .orElseThrow(() -> unknown(feedbackId));
    }

    private void decide(Feedback copy, long developerId, FeedbackDecisionAction action) {
        decisions.decide(
                copy.getWorkspaceId(),
                copy.getId(),
                developerId,
                new FeedbackDecisionInput(
                        action, null, action == FeedbackDecisionAction.WITHDRAW ? WITHDRAW_NOTE : RESTORE_NOTE));
    }

    private static List<CardProblemDTO> problems(FeedbackCardDTO card) {
        return switch (card) {
            case FeedbackCardDTO.Staged staged -> staged.problems();
            case FeedbackCardDTO.Posted posted -> posted.problems();
            default -> List.of();
        };
    }

    private static EntityNotFoundException unknown(UUID feedbackId) {
        return new EntityNotFoundException("Feedback", feedbackId.toString());
    }
}
