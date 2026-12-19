package de.tum.cit.aet.hephaestus.reviews.practices.review;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.practices.review.dto.ItemEventDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.review.dto.ReviewContentState;
import de.tum.cit.aet.hephaestus.reviews.practices.review.dto.SubmittedVersionDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.practices.trace.ItemTraceRepository;
import de.tum.cit.aet.hephaestus.work.integration.core.api.ItemRefDTO;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.SubmittedVersions;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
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
    private final SubmittedVersions submittedVersions;
    private final TeamContentReader teamContent;

    /**
     * The teams that the reader may read: one question to the content audience guard.
     * Also identifies the reviews whose submitted version ended.
     */
    TeamContent teamContent(long ws) {
        return teamContent.read(ws);
    }

    /** The reviewed work of {@code itemIds}, in one query. */
    Map<Long, ItemRefDTO> items(long ws, List<Long> itemIds) {
        return references.items(ws, itemIds);
    }

    /** Each kind in one query for the whole page. */
    PageRefs read(long ws, List<Review> page, @Nullable TeamContent content) {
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
        return new PageRefs(items, eventById, contentStates.forReader(ws, page, content));
    }

    /** Whether the reader reads {@code review}'s content (ADR 0167 decision 3). */
    boolean shows(long ws, Review review) {
        return contentStates.shows(ws, review);
    }

    /**
     * Whether {@code review}'s submitted version reads available now and no restriction withholds it. A review of
     * anything else reads available.
     */
    boolean available(long ws, Review review) {
        return contentStates.unavailable(ws, List.of(review)).isEmpty();
    }

    record PageRefs(
            Map<Long, ItemRefDTO> items, Map<UUID, ItemEventDTO> events, Map<UUID, ReviewContentState> states) {}

    /**
     * A member can see the version and version number for each team review.
     * The member can see the version's title while the version is available and the source is readable.
     */
    MemberView member(long ws, List<Review> page) {
        var refs = contentStates.reviewedVersions(ws, page);
        var versionRefs = Set.copyOf(refs.values());
        var numbers = versionRefs.isEmpty()
                ? Map.<SubmittedVersions.Ref, Integer>of()
                : submittedVersions.numbers(ws, versionRefs);
        // The titles first: an end is permanent, so a version that ended before or during this read reads ended in the
        // state read that follows, and its title is never shown.
        var titles = versionRefs.isEmpty()
                ? Map.<SubmittedVersions.Ref, String>of()
                : submittedVersions.titles(ws, versionRefs);
        var states = contentStates.onMemberRoutes(ws, page, refs);
        Map<UUID, SubmittedVersionDTO> versions = new HashMap<>();
        Map<UUID, String> named = new HashMap<>();
        refs.forEach((review, ref) -> {
            var number = numbers.get(ref);
            if (number != null)
                versions.put(review, new SubmittedVersionDTO("SUBMITTED_VERSION", ref.versionId(), number));
            var title = titles.get(ref);
            if (title != null && states.get(review) == ReviewContentState.SHOWN) named.put(review, title);
        });
        return new MemberView(states, versions, named);
    }

    /** A member's read of a page of team reviews; see {@link #member}. */
    record MemberView(
            Map<UUID, ReviewContentState> states, Map<UUID, SubmittedVersionDTO> versions, Map<UUID, String> titles) {
        ItemRefDTO titled(UUID review, ItemRefDTO item) {
            var title = titles.get(review);
            return title == null
                    ? item
                    : new ItemRefDTO(
                            item.id(),
                            item.kind(),
                            item.parentId(),
                            item.provider(),
                            item.label(),
                            title,
                            item.url(),
                            item.container(),
                            item.path(),
                            item.removedAt());
        }
    }

    private static ItemEventDTO eventOf(ItemTraceRepository.EventRow row) {
        return new ItemEventDTO(
                row.getId(),
                Long.toString(row.getItemId()),
                row.getName(),
                row.getItemVersion(),
                row.getOccurredAt(),
                row.getFoundBy(),
                row.getState(),
                ItemEventDTO.shownToStaff(row.getReason()),
                row.getDecidedAt(),
                row.getReviewId());
    }
}
