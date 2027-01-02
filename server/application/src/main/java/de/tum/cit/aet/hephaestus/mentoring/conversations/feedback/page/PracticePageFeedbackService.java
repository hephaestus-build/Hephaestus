package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.page;

import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.DeliveredFeedback;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.FeedbackCardCopyState;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.FeedbackCopySummaryDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.page.dto.PracticePageCardDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.page.dto.PracticePageCleanWorkDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.page.dto.PracticePageEvidenceDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.page.dto.PracticePageFeedbackDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.response.FeedbackResponse;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.response.FeedbackResponseRepository;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.response.FeedbackResponses;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.runs.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.trend.WorkResolution;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@ConditionalOnServerRole
public class PracticePageFeedbackService {
    private final DeliveredFeedback delivered;
    private final PracticePageFeedbackBasis basis;
    private final FeedbackResponseRepository responses;
    private final ProductReferenceQuery items;
    private final CurrentDeveloperLookup currentDeveloperLookup;
    private final Clock clock;

    @Transactional
    public List<PracticePageCardDTO> getOwnPracticePageFeedback(long workspaceId) {
        return ownFeedback(workspaceId, currentDeveloperLookup.currentDeveloperIdElseThrow(), true);
    }

    private List<PracticePageCardDTO> ownFeedback(long workspaceId, long reader, boolean open) {
        var cards = delivered.read(workspaceId, reader);
        if (cards.isEmpty()) return List.of();
        var practices = basis.practices(
                workspaceId, cards.stream().map(DeliveredFeedback.Card::check).toList());
        var evidence = cards.stream().collect(Collectors.toMap(DeliveredFeedback.Card::id, c -> List.of(c.check())));
        var changed = basis.practiceChangedAt(evidence);
        var resolutions = basis.workResolutions(workspaceId, cards, changed, clock.instant());
        var references = items.items(
                workspaceId,
                resolutions.values().stream()
                        .flatMap(resolution -> resolution.cleanWork().stream())
                        .map(work -> work.itemId())
                        .distinct()
                        .toList());
        var answers = responses.findCurrentForFeedbackIds(workspaceId, evidence.keySet()).stream()
                .collect(Collectors.toMap(FeedbackResponse::getFeedbackId, FeedbackResponses::dto));
        var opened = open
                ? delivered.openPage(
                        workspaceId,
                        reader,
                        cards.stream()
                                .filter(card ->
                                        practices.containsKey(card.check().practiceId()))
                                .toList())
                : Map.<UUID, Instant>of();
        List<PracticePageCardDTO> page = new ArrayList<>();
        for (var card : cards) {
            var check = card.check();
            var practice = practices.get(check.practiceId());
            if (practice == null) continue;
            var group = practice.group();
            var name = Objects.requireNonNull(practice.current().title());
            var answer = answers.get(card.id());
            var resolution = resolutions.getOrDefault(card.id(), WorkResolution.NONE);
            var closure = FeedbackClosure.onOwnPage(
                    resolution.resolvedAt(),
                    PracticePageFeedbackBasis.resolvedByDeveloperAt(answer),
                    changed.get(card.id()),
                    PracticePageFeedbackBasis.disagreedAt(answer));
            page.add(new PracticePageFeedbackDTO(
                    PracticePageCardDTO.FEEDBACK,
                    card.id(),
                    name,
                    card.text(),
                    null,
                    practice.slug(),
                    name,
                    group == null ? null : group.slug(),
                    group == null ? null : group.name(),
                    practice.current().whyItMatters(),
                    practice.current().whatGoodLooksLike(),
                    List.of(new PracticePageEvidenceDTO(
                            check.id(), check.reviewId(), card.item(), check.summary(), check.recordedAt())),
                    card.at(),
                    opened.get(card.id()),
                    WorkResolution.CLEAN_NEEDED,
                    resolution.cleanWork().stream()
                            .filter(work -> references.containsKey(work.itemId()))
                            .map(work -> new PracticePageCleanWorkDTO(
                                    work.checkId(),
                                    work.reviewId(),
                                    Objects.requireNonNull(references.get(work.itemId())),
                                    work.at()))
                            .toList(),
                    closure == null ? null : closure.at(),
                    closure == null ? null : closure.by(),
                    answer,
                    false,
                    card.onWork()
                            ? new FeedbackCopySummaryDTO(FeedbackCardCopyState.POSTED, null, card.removable())
                            : null));
        }
        return List.copyOf(page);
    }

    @Transactional(readOnly = true)
    public Map<Long, Integer> countOpen(long workspaceId, Collection<Long> developerIds) {
        if (developerIds.isEmpty()) return Map.of();
        long reader = currentDeveloperLookup.currentDeveloperIdElseThrow();
        if (!developerIds.contains(reader)) return Map.of();
        var count = ownFeedback(workspaceId, reader, false).stream()
                .filter(card -> card instanceof PracticePageFeedbackDTO feedback && feedback.closedAt() == null)
                .count();
        return Map.of(reader, Math.toIntExact(count));
    }
}
