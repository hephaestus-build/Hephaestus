package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.page;

import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.DeliveredFeedback;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.page.RecurringFeedbackRows.OnPage;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.page.RecurringFeedbackRows.RecurringFeedback;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.response.CurrentResponse;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.response.FeedbackResponseRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.feedback.dto.FeedbackResponseDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CriterionAnswers;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CriterionAnswers.Clean;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CriterionAnswers.Course;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CriterionAnswers.Written;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackResolution;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackUsefulness;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** The recurring feedback of a person as it stands now: what it rests on, what became of it, and its comment. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class RecurringCards {
    /** How long a closed card stays. */
    static final Duration CLOSED_CARD_STAYS = Duration.ofDays(30);

    private final RecurringFeedbackRows rows;
    private final CriterionAnswers answers;
    private final FeedbackResponseRepository responses;
    private final DeliveredFeedback delivered;
    private final TransactionTemplate transactions;
    private final Clock clock;

    /**
     * @param comment the newest comment on the work about the same answers, if this card is the one that shows it
     * @param worded false when the words rest on something that no longer counts or that the person cannot open. Only
     *     the comment keeps such a card
     */
    record Card(
            RecurringFeedback feedback,
            boolean replaced,
            boolean worded,
            Course course,
            FeedbackResponseDTO response,
            @Nullable FeedbackClosure closure,
            DeliveredFeedback.@Nullable Card comment) {
        /** A question with other words starts anew, so work that answers it shows nothing about this card. */
        List<Clean> clean() {
            return course.questionChangedAt() == null ? course.clean() : List.of();
        }
    }

    /** What the page shows, newest first. */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public List<Card> read(long workspace, long account) {
        return shown(workspace, account).toList();
    }

    /** The newest card about each question without its comment, also one that the page no longer shows. */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public Map<Long, Card> newest(long workspace, long account) {
        return cards(workspace, account, List.of()).stream()
                .filter(card -> !card.replaced())
                .collect(Collectors.toMap(
                        card -> card.feedback().criterion(), Function.identity(), (newer, _) -> newer));
    }

    private Stream<Card> shown(long workspace, long account) {
        var oldest = clock.instant().minus(CLOSED_CARD_STAYS);
        var comments = delivered.read(workspace, account).stream()
                .filter(DeliveredFeedback.Card::onWork)
                .toList();
        return cards(workspace, account, comments).stream()
                .filter(card -> card.comment() != null
                        || (card.worded()
                                && (card.closure() == null
                                        || !card.closure().at().isBefore(oldest))));
    }

    private List<Card> cards(long workspace, long account, List<DeliveredFeedback.Card> comments) {
        var page = rows.onPage(
                workspace,
                account,
                comments.stream()
                        .flatMap(comment -> comment.origin().checks().stream())
                        .distinct()
                        .toList());
        if (page.isEmpty()) return List.of();
        var courses = answers.courses(
                workspace,
                account,
                page.stream()
                        .map(OnPage::feedback)
                        .map(one -> new Written(one.id(), one.criterion(), one.preparedAt(), one.checks()))
                        .toList());
        var ids = page.stream().map(row -> row.feedback().id()).toList();
        var current = responses(() -> responses.findCurrentOnPage(workspace, ids));
        var atReplacement = responses(() -> responses.findAtReplacement(workspace, ids));
        var free = new ArrayList<>(comments);
        var cards = new ArrayList<Card>();
        for (var row : page) {
            var feedback = row.feedback();
            var course = courses.get(feedback.id());
            // An erasure took the card between the two reads.
            if (course == null) continue;
            var own = free.stream()
                    .filter(comment -> !Collections.disjoint(
                            feedback.checks(), comment.origin().checks()))
                    .toList();
            // A comment has one card, the newest about its answers.
            free.removeAll(own);
            var comment = own.isEmpty() ? null : own.getFirst();
            boolean worded = row.stays() && course.closed().isEmpty();
            var answer = current.get(feedback.id());
            var closure = closure(course, row.replacedAt() == null ? answer : atReplacement.get(feedback.id()), row);
            cards.add(new Card(
                    feedback, row.replacedAt() != null, worded, course, response(answer, course), closure, comment));
        }
        return List.copyOf(cards);
    }

    /** The comment on the work that this card shows. */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public Optional<DeliveredFeedback.Card> comment(long workspace, long account, UUID id) {
        return shown(workspace, account)
                .filter(card -> card.feedback().id().equals(id))
                .findFirst()
                .map(Card::comment);
    }

    private static @Nullable FeedbackClosure closure(Course course, @Nullable CurrentResponse answer, OnPage row) {
        var markedAt = answer != null
                        && (FeedbackResolution.ADDRESSED.name().equals(answer.resolution())
                                || FeedbackResolution.NOT_APPLICABLE.name().equals(answer.resolution()))
                ? answer.createdAt()
                : null;
        var changed = course.questionChangedAt();
        var disagreement = course.disagreement();
        return FeedbackClosure.onOwnPage(
                changed == null ? course.resolvedAt() : null,
                markedAt,
                changed,
                disagreement == null || row.replacedAt() != null ? null : disagreement.at());
    }

    /** A disagreement is a dispute in the Review, and takes the place of the mark that the card holds itself. */
    static FeedbackResponseDTO response(@Nullable CurrentResponse answer, Course course) {
        var disagreement = course.disagreement();
        if (disagreement == null) return answer == null ? FeedbackResponseDTO.empty() : answer.dto();
        return new FeedbackResponseDTO(
                answer == null || answer.cleared() ? null : answer.id(),
                FeedbackResolution.DISAGREE,
                answer == null || answer.usefulness() == null ? null : FeedbackUsefulness.valueOf(answer.usefulness()),
                disagreement.reason(),
                // Everyone who can read the Review sees a dispute, so the admins can too.
                true,
                disagreement.at());
    }

    private Map<UUID, CurrentResponse> responses(Supplier<List<CurrentResponse>> read) {
        return Objects.requireNonNull(transactions.execute(_ -> read.get())).stream()
                .collect(Collectors.toMap(CurrentResponse::target, Function.identity()));
    }
}
