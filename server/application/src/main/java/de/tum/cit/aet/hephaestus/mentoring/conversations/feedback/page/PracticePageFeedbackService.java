package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.page;

import de.tum.cit.aet.hephaestus.context.queries.ItemRefDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.FeedbackCardCopyState;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.FeedbackCopySummaryDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.page.RecurringCards.Card;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.page.RecurringFeedbackNames.Named;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.page.dto.PracticePageCardDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.page.dto.PracticePageCleanWorkDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.page.dto.PracticePageCopyOnlyDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.page.dto.PracticePageEvidenceDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.page.dto.PracticePageFeedbackDTO;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CriterionAnswers;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.runs.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.history.ProfileFeedbackFacts;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@RequiredArgsConstructor
@ConditionalOnServerRole
@Transactional(propagation = Propagation.NOT_SUPPORTED)
public class PracticePageFeedbackService implements ProfileFeedbackFacts {
    private final RecurringCards cards;
    private final RecurringFeedbackRows rows;
    private final RecurringFeedbackNames names;
    private final ProductReferenceQuery items;
    private final CurrentDeveloperLookup developer;
    private final Removals removals;
    private final TransactionTemplate transactions;
    private final Clock clock;

    /**
     * The person's cards, newest first. A card whose words the page cannot show stays as {@code COPY_ONLY} while its
     * comment is on the work. Only a card that shows its words records a first read.
     */
    public List<PracticePageCardDTO> getOwnPracticePageFeedback(long workspaceId) {
        long reader = developer.currentDeveloperIdElseThrow();
        var read = cards.read(workspaceId, reader);
        if (read.isEmpty()) return List.of();
        var named = names.of(
                workspaceId,
                read.stream().flatMap(card -> card.course().problems().stream()).toList());
        var references = items.items(
                workspaceId,
                read.stream()
                        .flatMap(card -> Stream.concat(
                                card.course().problems().stream().map(CriterionAnswers.Problem::item),
                                card.clean().stream().map(CriterionAnswers.Clean::item)))
                        .collect(Collectors.toSet()));
        // As the database keeps it, so the first read says the same as every later one.
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        var page = new ArrayList<PracticePageCardDTO>();
        var shown = new ArrayList<Card>();
        for (var card : read) {
            var words = card.worded() ? words(card, named, references, now) : null;
            if (words != null) {
                page.add(words);
                shown.add(card);
            } else if (card.comment() != null) {
                page.add(new PracticePageCopyOnlyDTO(
                        card.feedback().id(),
                        card.comment().item(),
                        card.feedback().preparedAt(),
                        Objects.requireNonNull(copy(card)),
                        card.comment().removable() ? card.comment().id() : null));
            }
        }
        boolean present = Boolean.TRUE.equals(transactions.execute(_ -> {
            if (!removals.holdForAccount(reader, Removals.AccountWrite.CONTENT)) return false;
            rows.read(
                    workspaceId,
                    reader,
                    shown.stream().map(card -> card.feedback().id()).toList(),
                    now);
            return true;
        }));
        return present ? List.copyOf(page) : List.of();
    }

    /** The cards with words that are still open. Counting them is no read of them. */
    @Override
    public Map<Long, Integer> countOpen(long workspaceId, Collection<Long> developerIds) {
        if (developerIds.isEmpty()) return Map.of();
        long reader = developer.currentDeveloperIdElseThrow();
        if (!developerIds.contains(reader)) return Map.of();
        var open = cards.read(workspaceId, reader).stream()
                .filter(card -> card.worded() && card.closure() == null)
                .count();
        return Map.of(reader, Math.toIntExact(open));
    }

    /** Null when the work that the words rest on can no longer be named. */
    private static @Nullable PracticePageFeedbackDTO words(
            Card card, Map<Long, Named> names, Map<Long, ItemRefDTO> references, Instant now) {
        var course = card.course();
        if (course.problems().isEmpty()
                || !course.problems().stream().allMatch(problem -> references.containsKey(problem.item()))) return null;
        // The newest answer has the newest words of the question.
        var problem = course.problems().getFirst();
        var named = Objects.requireNonNull(names.get(problem.version()));
        var entry = named.entry();
        var competency = named.competency();
        var feedback = card.feedback();
        var closure = card.closure();
        return new PracticePageFeedbackDTO(
                card.replaced() ? PracticePageCardDTO.REPLACED : PracticePageCardDTO.FEEDBACK,
                feedback.id(),
                feedback.headline(),
                feedback.text(),
                feedback.nextStep(),
                entry == null ? null : entry.key(),
                named.name(),
                competency == null ? null : competency.key(),
                competency == null ? null : competency.name(),
                course.problems().stream()
                        .map(one -> new PracticePageEvidenceDTO(
                                one.check(),
                                one.review(),
                                Objects.requireNonNull(references.get(one.item())),
                                one.findings().isEmpty()
                                        ? null
                                        : one.findings().getFirst().statement(),
                                one.at()))
                        .toList(),
                feedback.preparedAt(),
                feedback.readAt() == null ? now : feedback.readAt(),
                CriterionAnswers.CLEAN_NEEDED,
                card.clean().stream()
                        .filter(work -> references.containsKey(work.item()))
                        .map(work -> new PracticePageCleanWorkDTO(
                                work.check(),
                                work.review(),
                                Objects.requireNonNull(references.get(work.item())),
                                work.at()))
                        .toList(),
                closure == null ? null : closure.at(),
                closure == null ? null : closure.by(),
                card.response(),
                false,
                copy(card));
    }

    private static @Nullable FeedbackCopySummaryDTO copy(Card card) {
        var comment = card.comment();
        return comment == null
                ? null
                : new FeedbackCopySummaryDTO(FeedbackCardCopyState.POSTED, null, comment.removable());
    }
}
