package de.tum.cit.aet.hephaestus.practices.review;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.api.ItemRefDTO;
import de.tum.cit.aet.hephaestus.practices.review.dto.ItemEventDTO;
import de.tum.cit.aet.hephaestus.practices.review.dto.ReviewContentState;
import de.tum.cit.aet.hephaestus.practices.review.model.Review;
import de.tum.cit.aet.hephaestus.practices.trace.ItemTraceRepository;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * What a page of reviews refers to: the reviewed work, the event that started each review, and how much of each review's
 * content the read shows.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ReviewReferences {
    private final ProductReferenceQuery references;
    private final ItemTraceRepository events;
    private final ReviewContentStates contentStates;
    private final TeamReaders teamReaders;

    /** The teams that the reader may read: one question to the content audience guard. */
    Set<UUID> readableTeams(long ws) {
        return teamReaders.readableTeams(ws);
    }

    /** Each kind in one query for the whole page. */
    PageRefs read(long ws, List<Review> page) {
        var items = references.items(
                ws, page.stream().map(Review::getItemId).distinct().toList());
        var eventIds = page.stream()
                .map(Review::getEventId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        Map<UUID, ItemEventDTO> eventById = eventIds.isEmpty()
                ? Map.of()
                : events.events(ws, eventIds).stream()
                        .collect(Collectors.toMap(ItemTraceRepository.EventRow::getId, ReviewReferences::eventOf));
        return new PageRefs(items, eventById, contentStates.forReader(ws, page));
    }

    /** Whether the reader reads {@code review}'s content (ADR 0167 decision 3). */
    boolean shows(long ws, Review review) {
        return contentStates.shows(ws, review);
    }

    record PageRefs(
            Map<Long, ItemRefDTO> items, Map<UUID, ItemEventDTO> events, Map<UUID, ReviewContentState> states) {}

    private static ItemEventDTO eventOf(ItemTraceRepository.EventRow row) {
        return new ItemEventDTO(
                row.getId(),
                Long.toString(row.getItemId()),
                row.getName(),
                row.getItemVersion(),
                row.getOccurredAt(),
                row.getFoundBy(),
                row.getState(),
                row.getReason(),
                row.getDecidedAt(),
                row.getReviewId());
    }
}
