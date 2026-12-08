package de.tum.cit.aet.hephaestus.practices.feedback.command;

import static de.tum.cit.aet.hephaestus.practices.feedback.command.CardCommandRejectedException.Reason.NOT_ALLOWED_NOW;
import static de.tum.cit.aet.hephaestus.practices.feedback.command.CardCommandRejectedException.Reason.NOT_YET_AVAILABLE;
import static de.tum.cit.aet.hephaestus.practices.feedback.command.CardCommandRejectedException.Reason.OPERATION_ID_REUSED;
import static de.tum.cit.aet.hephaestus.practices.feedback.command.CardCommandRejectedException.Reason.PERSON_ERASED;
import static de.tum.cit.aet.hephaestus.practices.feedback.command.CardCommandRejectedException.Reason.STALE_REVISION;

import de.tum.cit.aet.hephaestus.core.exception.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.feedback.FeedbackCardService;
import de.tum.cit.aet.hephaestus.practices.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.practices.feedback.decision.FeedbackDecisionService;
import de.tum.cit.aet.hephaestus.practices.feedback.dto.CardCommandDTO;
import de.tum.cit.aet.hephaestus.practices.feedback.dto.FeedbackCardDTO;
import de.tum.cit.aet.hephaestus.practices.feedback.dto.FeedbackCardDTO.CardProblemDTO;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackDecisionAction;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackDecisionInput;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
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

    private final FeedbackCardService cards;
    private final FeedbackRepository feedback;
    private final FeedbackDecisionService decisions;
    private final CardCommandRepository commands;
    private final PersonDataWriteFence privacy;
    private final Clock clock;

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
        if (row != null) feedback.lockByIdAndWorkspaceId(row.getId(), workspaceId);
        var stored = commands.findById(request.operationId());
        if (stored.isPresent()) {
            var command = stored.get();
            if (command.getWorkspaceId() == workspaceId
                    && command.getFeedbackId().equals(feedbackId)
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
        // WITHDRAW is the only command that a card allows before the person's POST_EXACT.
        decisions.decide(
                workspaceId,
                copy.getId(),
                read.developerId(),
                new FeedbackDecisionInput(FeedbackDecisionAction.WITHDRAW, null, WITHDRAW_NOTE, null));
        return CardCommandDTO.of(commands.save(CardCommand.builder()
                .operationId(request.operationId())
                .workspaceId(workspaceId)
                .feedbackId(feedbackId)
                .copyFeedbackId(copy.getId())
                .command(request.command())
                .state(CardCommandState.PENDING)
                // The column keeps microseconds, so the first answer equals every later read.
                .confirmedAt(clock.instant().truncatedTo(ChronoUnit.MICROS))
                .build()));
    }

    /** A command confirmed on this card, with the card's uniform not-found answer. */
    @Transactional(readOnly = true)
    public CardCommandDTO command(long workspaceId, UUID feedbackId, UUID operationId) {
        cards.read(workspaceId, feedbackId);
        return commands.findByOperationIdAndWorkspaceIdAndFeedbackId(operationId, workspaceId, feedbackId)
                .map(CardCommandDTO::of)
                .orElseThrow(() -> unknown(feedbackId));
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
