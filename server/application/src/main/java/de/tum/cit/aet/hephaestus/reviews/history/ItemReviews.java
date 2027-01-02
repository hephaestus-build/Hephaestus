package de.tum.cit.aet.hephaestus.reviews.history;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.queries.ItemRefDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.history.dto.ReviewRefDTO;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.runs.ItemReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewEventHistory;
import de.tum.cit.aet.hephaestus.reviews.runs.WorkReadAccess;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ItemEventDTO;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
@NamedInterface(name = "run-records", propagate = false)
public class ItemReviews {
    private final ReviewEventHistory history;
    private final ProductReferenceQuery references;
    private final ReviewSummaryQueryService reviewQuery;
    private final ItemReviewRepository ledger;
    private final ItemQuestions questions;
    private final WorkReadAccess access;

    @NamedInterface(name = "run-records", propagate = false)
    public record History(List<ReviewRefDTO> reviews, List<Question> questions) {}

    @NamedInterface(name = "run-records", propagate = false)
    public record Question(
            UUID reviewId,
            String workflow,
            long version,
            String question,
            int answered,
            int notApplicable,
            int inconclusive,
            List<String> omissions) {}

    /** The reviews of the item that this admin may read. A trial of another admin needs access to the work. */
    public History history(long ws, long itemId, long readerAccountId) {
        var history = ledger.reviewsForItem(ws, itemId).stream()
                .filter(review -> access.permitsInHistory(review, readerAccountId))
                .toList();
        if (history.isEmpty()) return new History(List.of(), List.of());
        var refs = reviewQuery.refs(ws, history, false);
        return new History(List.copyOf(refs.values()), questions.of(ws, itemId, refs.keySet()));
    }

    /**
     * The item as the item routes show it: a board reads as unknown (ADR 0167 decision 3).
     */
    public ItemRefDTO requireItem(long ws, long itemId) {
        var item = references.items(ws, List.of(itemId)).get(itemId);
        if (item == null || new ItemKind(item.kind()).isCapturedWork())
            throw new EntityNotFoundException("Item", Long.toString(itemId));
        return item;
    }

    /** The events without the reasons of their decisions. */
    public Page<ItemEventDTO> events(long workspaceId, long itemId, Pageable page) {
        requireItem(workspaceId, itemId);
        return history.page(workspaceId, itemId, page, false);
    }

    /** The events for this admin. On work with one author a reason points to that person, so it needs access to the work. */
    public Page<ItemEventDTO> eventsForAdmin(long workspaceId, long itemId, Pageable page, long readerAccountId) {
        requireItem(workspaceId, itemId);
        return history.page(
                workspaceId,
                itemId,
                page,
                access.permits(workspaceId, new WorkReadAccess.Reviewed(null, itemId), readerAccountId));
    }
}
