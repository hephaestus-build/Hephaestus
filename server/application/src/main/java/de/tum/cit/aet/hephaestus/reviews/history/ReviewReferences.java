package de.tum.cit.aet.hephaestus.reviews.history;

import de.tum.cit.aet.hephaestus.accounts.identities.dto.AccountRefDTO;
import de.tum.cit.aet.hephaestus.context.queries.ItemRefDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewEventHistory;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ItemEventDTO;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * What a page of reviews refers to: the reviewed work and the event that started each review.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ReviewReferences {
    private final ProductReferenceQuery references;
    private final ReviewEventHistory events;

    /** The reviewed work of {@code itemIds}, in one query. */
    Map<Long, ItemRefDTO> items(long ws, List<Long> itemIds) {
        return references.items(ws, itemIds);
    }

    /** Who requested {@code review}; null when no person did, or after their erasure. */
    @Nullable
    AccountRefDTO requester(Review review) {
        var id = review.getRequestedById();
        return id == null
                ? null
                : references.accounts(review.getWorkspaceId(), List.of(id)).get(id);
    }

    /** Loads the event facts and their decisions in batches for the whole page. */
    PageRefs read(long ws, List<Review> page) {
        var items = references.items(
                ws, page.stream().map(Review::getItemId).distinct().toList());
        var eventIds = page.stream()
                .map(Review::getEventId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        var eventById = events.references(ws, eventIds);
        return new PageRefs(items, eventById);
    }

    record PageRefs(Map<Long, ItemRefDTO> items, Map<UUID, ItemEventDTO> events) {}
}
