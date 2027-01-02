package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.page;

import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.DeliveredFeedback;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.FeedbackResponseRequestDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.page.RecurringCards.Card;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.response.CurrentResponse;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.response.FeedbackResponseRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.MentoringProblems;
import de.tum.cit.aet.hephaestus.reviews.checks.feedback.dto.FeedbackResponseDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CriterionAnswers;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackResolution;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackUsefulness;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.server.ResponseStatusException;

/**
 * What a person answers to a card of recurring feedback. A disagreement is a dispute in the Reviews. The card itself
 * keeps every other answer.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.NOT_SUPPORTED)
public class RecurringCardAnswers {
    private final RecurringCards cards;
    private final RecurringFeedbackRows rows;
    private final CriterionAnswers answers;
    private final FeedbackResponseRepository responses;
    private final DeliveredFeedback delivered;
    private final PersonDataCopyFence copies;
    private final Removals removals;
    private final TransactionTemplate transactions;

    /** @param changed whether the person chose another resolution than before */
    public record Answered(FeedbackResponseDTO response, boolean changed) {}

    /** What the person answered last, or nothing when they have no such card. */
    public Optional<FeedbackResponseDTO> find(long workspace, long account, UUID id) {
        return card(workspace, account, id).map(Card::response);
    }

    /** Nothing when the person has no such card. Repeating the same request has no effect. */
    public Optional<Answered> answer(long workspace, long account, UUID id, FeedbackResponseRequestDTO request) {
        var found = card(workspace, account, id);
        if (found.isEmpty()) return Optional.empty();
        var card = found.get();
        boolean disagrees = request.resolution() == FeedbackResolution.DISAGREE;
        var comment = disagrees && Boolean.TRUE.equals(request.removeComment()) ? requireComment(card) : null;
        var changed = write(workspace, account, card, comment, before -> {
            // A page that says who reads the answer also names the answer that it showed.
            if (request.adminsMayRead() != null
                    && !same(before, request)
                    && !Objects.equals(before.id(), request.replacesId()))
                throw new ErrorResponseException(
                        HttpStatus.CONFLICT, MentoringProblems.changedSinceShown("answer"), null);
            if (comment != null) delivered.withdraw(workspace, comment);
            // A standing dispute keeps its reason, so another reason is a new dispute.
            if (before.resolution() == FeedbackResolution.DISAGREE
                    && !(disagrees && Objects.equals(before.comment(), request.comment())))
                answers.agree(workspace, account, card.feedback().checks());
            if (disagrees) answers.disagree(workspace, account, card.feedback().checks(), request.comment());
            keep(
                    workspace,
                    account,
                    id,
                    disagrees ? null : request.resolution(),
                    request.usefulness(),
                    disagrees ? null : request.comment(),
                    Boolean.TRUE.equals(request.adminsMayRead()));
            return before.resolution() != request.resolution();
        });
        return changed.flatMap(other -> find(workspace, account, id).map(response -> new Answered(response, other)));
    }

    /** Takes the whole answer back. Nothing when the person has no such card. */
    public Optional<FeedbackResponseDTO> clear(long workspace, long account, UUID id) {
        var found = card(workspace, account, id);
        if (found.isEmpty()) return Optional.empty();
        var card = found.get();
        return write(workspace, account, card, null, before -> {
                    if (before.resolution() == FeedbackResolution.DISAGREE)
                        answers.agree(workspace, account, card.feedback().checks());
                    keep(workspace, account, id, null, null, null, false);
                    return true;
                })
                .flatMap(_ -> find(workspace, account, id));
    }

    /** A card that shows only its comment has no words that the person could answer. */
    private Optional<Card> card(long workspace, long account, UUID id) {
        return cards.read(workspace, account).stream()
                .filter(card -> card.worded() && card.feedback().id().equals(id))
                .findFirst();
    }

    private static boolean same(FeedbackResponseDTO before, FeedbackResponseRequestDTO request) {
        return before.resolution() == request.resolution()
                && before.usefulness() == request.usefulness()
                && Objects.equals(before.comment(), request.comment());
    }

    private static DeliveredFeedback.Card requireComment(Card card) {
        var comment = card.comment();
        if (comment == null)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Hephaestus cannot remove this comment.");
        return comment;
    }

    /**
     * Two answers of one person wait for each other here, so the second one reads the first. Nothing when the card is
     * gone.
     *
     * @param comment the comment that the change removes, or null
     */
    private Optional<Boolean> write(
            long workspace,
            long account,
            Card card,
            DeliveredFeedback.@Nullable Card comment,
            Predicate<FeedbackResponseDTO> change) {
        return Objects.requireNonNull(transactions.execute(_ -> {
            // A dispute needs this fence, and an erasure can hold it while it waits for the card.
            copies.holdForCapture();
            if (!removals.holdForAccount(account, Removals.AccountWrite.CONTENT))
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT, "Your account cannot change feedback responses.");
            if (comment != null) delivered.hold(workspace, account, comment);
            if (!rows.hold(workspace, account, card.feedback().id())) return Optional.empty();
            return Optional.of(change.test(current(workspace, account, card)));
        }));
    }

    private FeedbackResponseDTO current(long workspace, long account, Card card) {
        var problems = card.course().problems().stream()
                .map(CriterionAnswers.Problem::check)
                .collect(Collectors.toSet());
        return RecurringCards.response(
                responses.findCurrentOnPage(workspace, List.of(card.feedback().id())).stream()
                        .findFirst()
                        .orElse(null),
                answers.disagreement(workspace, account, problems));
    }

    private void keep(
            long workspace,
            long account,
            UUID id,
            @Nullable FeedbackResolution resolution,
            @Nullable FeedbackUsefulness usefulness,
            @Nullable String comment,
            boolean adminsMayRead) {
        var current =
                responses.findCurrentOnPage(workspace, List.of(id)).stream().findFirst();
        var name = resolution == null ? null : resolution.name();
        var rating = usefulness == null ? null : usefulness.name();
        boolean empty = name == null && rating == null && comment == null;
        if (current.map(row -> Objects.equals(row.resolution(), name)
                        && Objects.equals(row.usefulness(), rating)
                        && Objects.equals(row.comment(), comment))
                .orElse(empty)) return;
        // A change of an answer that was closed to the admins opens nothing.
        boolean open = adminsMayRead
                && current.filter(row -> !row.cleared())
                        .map(CurrentResponse::adminsMayRead)
                        .orElse(true);
        responses.append(UUID.randomUUID(), workspace, account, id, null, null, name, rating, comment, !empty && open);
    }
}
