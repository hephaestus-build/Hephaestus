package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.OwnItemFeedbackDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.response.CurrentResponse;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.response.FeedbackResponseRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.CheckComment;
import de.tum.cit.aet.hephaestus.reviews.checks.CheckFeedback;
import de.tum.cit.aet.hephaestus.reviews.checks.feedback.dto.FeedbackResponseDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.feedback.dto.OwnFeedbackRefDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackState;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** The same confirmed message backs the author's card, Check and evidence preview. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class CheckFeedbackQuery implements CheckFeedback, CheckComment {
    private final DeliveredFeedback delivered;
    private final FeedbackResponseRepository responses;

    @Override
    public Map<UUID, List<OwnFeedbackRefDTO>> own(long workspaceId, long developerId, Collection<UUID> checkIds) {
        if (checkIds.isEmpty()) return Map.of();
        var cards = delivered.read(workspaceId, developerId).stream()
                .filter(card -> !Collections.disjoint(card.origin().checks(), checkIds))
                .toList();
        var latest = responses(workspaceId, cards);
        Map<UUID, List<OwnFeedbackRefDTO>> byCheck = new HashMap<>();
        for (var card : cards) {
            for (var check : card.origin().checks())
                byCheck.computeIfAbsent(check, ignored -> new ArrayList<>())
                        .add(reference(card, latest.get(card.id())));
        }
        return byCheck;
    }

    /** The feedback that reached the person about one item, newest first. */
    List<OwnItemFeedbackDTO> ownOnItem(long workspaceId, long developerId, long itemId) {
        var cards = delivered.read(workspaceId, developerId).stream()
                .filter(card -> card.delivery().item() == itemId)
                .toList();
        var latest = responses(workspaceId, cards);
        return cards.stream()
                .filter(card -> card.origin().reviewId() != null)
                .map(card -> new OwnItemFeedbackDTO(
                        Objects.requireNonNull(card.origin().reviewId()), reference(card, latest.get(card.id()))))
                .toList();
    }

    private Map<UUID, FeedbackResponseDTO> responses(long workspaceId, List<DeliveredFeedback.Card> cards) {
        if (cards.isEmpty()) return Map.of();
        return responses
                .findCurrent(
                        workspaceId,
                        cards.stream().map(DeliveredFeedback.Card::id).toList())
                .stream()
                .collect(Collectors.toMap(CurrentResponse::target, CurrentResponse::dto));
    }

    private static OwnFeedbackRefDTO reference(DeliveredFeedback.Card card, @Nullable FeedbackResponseDTO response) {
        return new OwnFeedbackRefDTO(
                card.id(),
                card.onWork() ? FeedbackDestination.ON_WORK : FeedbackDestination.CONVERSATION,
                FeedbackState.DELIVERED,
                card.at(),
                response,
                card.onWork() ? List.of(card.copy()) : List.of());
    }

    @Override
    public Optional<Summary> summary(long workspaceId, long developerId, UUID reviewId, long itemId, UUID checkId) {
        return delivered.read(workspaceId, developerId).stream()
                .filter(DeliveredFeedback.Card::onWork)
                .filter(card -> card.origin().checks().contains(checkId)
                        && reviewId.equals(card.origin().reviewId())
                        && card.delivery().item() == itemId)
                .filter(card -> !card.text().isBlank() && card.text().length() <= 8192)
                .map(card -> new Summary(card.text(), card.at(), card.at()))
                .findFirst();
    }
}
