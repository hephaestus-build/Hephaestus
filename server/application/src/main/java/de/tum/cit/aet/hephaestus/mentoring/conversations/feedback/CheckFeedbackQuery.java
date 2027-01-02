package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.learning.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.response.FeedbackResponse;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.response.FeedbackResponseRepository;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.response.FeedbackResponses;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.CheckComment;
import de.tum.cit.aet.hephaestus.reviews.checks.CheckFeedback;
import de.tum.cit.aet.hephaestus.reviews.checks.QuoteAccess;
import de.tum.cit.aet.hephaestus.reviews.checks.feedback.dto.OwnFeedbackRefDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.QuotesInText;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** The same confirmed message backs the author's card, Check and evidence preview. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class CheckFeedbackQuery implements CheckFeedback, CheckComment {
    private final DeliveredFeedback delivered;
    private final FeedbackResponseRepository responses;
    private final QuotesInText quotes;

    @Override
    public Map<UUID, List<OwnFeedbackRefDTO>> own(long workspaceId, long developerId, Collection<UUID> checkIds) {
        if (checkIds.isEmpty()) return Map.of();
        var cards = delivered.read(workspaceId, developerId).stream()
                .filter(card -> checkIds.contains(card.check().id()))
                .toList();
        if (cards.isEmpty()) return Map.of();
        var latest = responses
                .findCurrentForFeedbackIds(
                        workspaceId,
                        cards.stream().map(DeliveredFeedback.Card::id).toList())
                .stream()
                .collect(Collectors.toMap(FeedbackResponse::getFeedbackId, FeedbackResponses::dto));
        Map<UUID, List<OwnFeedbackRefDTO>> byCheck = new HashMap<>();
        for (var card : cards) {
            byCheck.computeIfAbsent(card.check().id(), ignored -> new ArrayList<>())
                    .add(new OwnFeedbackRefDTO(
                            card.id(),
                            card.onWork() ? FeedbackDestination.ON_WORK : FeedbackDestination.CONVERSATION,
                            FeedbackState.DELIVERED,
                            card.at(),
                            latest.get(card.id()),
                            card.onWork() ? List.of(card.copy()) : List.of()));
        }
        return byCheck;
    }

    @Override
    public Optional<Summary> summary(long workspaceId, long developerId, UUID reviewId, long itemId, UUID checkId) {
        return delivered.read(workspaceId, developerId).stream()
                .filter(DeliveredFeedback.Card::onWork)
                .filter(card -> card.check().id().equals(checkId)
                        && card.check().reviewId().equals(reviewId)
                        && card.check().itemId() == itemId)
                .filter(card -> !card.text().isBlank() && card.text().length() <= 8192)
                .map(card -> new Summary(card.text(), card.check().recordedAt(), card.at()))
                .findFirst();
    }

    @Override
    public Map<UUID, String> guidance(long workspaceId, long developerId, Set<UUID> ids, QuoteAccess access) {
        if (ids.isEmpty()) return Map.of();
        var cards = delivered.read(workspaceId, developerId);
        var basis = cards.stream()
                .collect(Collectors.groupingBy(
                        card -> card.delivery().receipt(),
                        Collectors.mapping(card -> card.check().id(), Collectors.toList())));
        var newest = new HashMap<UUID, DeliveredFeedback.Card>();
        for (var card : cards) {
            var id = card.check().id();
            if (ids.contains(id)) newest.putIfAbsent(id, card);
        }
        var words = quotes.of(
                workspaceId,
                newest.entrySet().stream()
                        .collect(Collectors.toMap(
                                Map.Entry::getKey,
                                row -> basis.get(row.getValue().delivery().receipt()))),
                access);
        return newest.entrySet().stream()
                .collect(Collectors.toMap(
                        Map.Entry::getKey,
                        row -> Objects.requireNonNull(words.get(row.getKey()))
                                .shown(row.getValue().text())));
    }
}
