package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.OwnItemEventDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.OwnItemReviewDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.model.Review;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.PageRequest;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@NamedInterface(name = "run-records", propagate = false)
public class OwnItemReviews {
    private final ItemReviews query;
    private final ReviewSummaryQueryService reviewQuery;
    private final CheckRepository checks;
    private final CurrentDeveloperLookup developer;
    private final ItemDescriptorRegistry itemOptions;
    private final ReviewLiveQueryService liveReviews;
    private final RunSummaries runs;
    private final ReviewRequestTransactions transactions;
    private final OwnerScope owners;

    /** The newest review of the item that the reader is in or requested. */
    @Transactional(readOnly = true)
    public @Nullable OwnItemReviewDTO latest(long ws, long itemId) {
        var account = developer.currentDeveloperId();
        if (account.isEmpty()) return null;
        owners.keepWorkspaceJob(ws);
        var id = checks.latestOwnTraceId(ws, itemId, account.get());
        if (id.isEmpty()) return null;
        try {
            return own(ws, itemId, id.get());
        } catch (EntityNotFoundException gone) {
            // The review is no longer one the reader may see.
            return null;
        }
    }

    @Transactional(readOnly = true)
    public OwnItemReviewDTO own(long ws, long itemId, UUID reviewId) {
        return read(ws, itemId, reviewId, developer.currentDeveloperIdElseThrow())
                .trace();
    }

    public Progress followed(long ws, UUID reviewId) {
        return followed(ws, reviewQuery.require(ws, reviewId).getItemId(), reviewId);
    }

    private record Followed(Review review, ReviewLiveQueryService.OwnState state, OwnItemReviewDTO trace) {}

    /**
     * The trace with the progress of its review. It also opens before the review has an answer. The
     * runs are read in a transaction of their own. The one of the trace ends first, so that a page holds one connection.
     */
    public Progress followed(long ws, long itemId, UUID reviewId) {
        long account = developer.currentDeveloperIdElseThrow();
        var read = transactions.read(() -> read(ws, itemId, reviewId, account));
        var trace = read.trace();
        var execution = runs.ownSummary(read.review(), account, read.state().involved());
        return new Progress(trace, read.state(), execution);
    }

    @NamedInterface(name = "run-records", propagate = false)
    public record Progress(
            OwnItemReviewDTO item, ReviewLiveQueryService.OwnState state, RunSummaries.Summary execution) {}

    private Followed read(long ws, long itemId, UUID reviewId, long account) {
        var item = query.requireItem(ws, itemId);
        var state = liveReviews.requireOwn(ws, itemId, reviewId, account);
        var review = reviewQuery.require(ws, reviewId);
        return new Followed(
                review,
                state,
                new OwnItemReviewDTO(
                        item,
                        reviewQuery.ownRef(review),
                        state.involved()
                                ? query.events(ws, itemId, PageRequest.ofSize(100)).stream()
                                        .map(e -> new OwnItemEventDTO(
                                                e.name(), displayName(item.kind(), e.name()), e.occurredAt()))
                                        .toList()
                                : List.of(),
                        List.of()));
    }

    private String displayName(String kind, String eventName) {
        return itemOptions.all().stream()
                .filter(descriptor -> descriptor.kind().value().equals(kind))
                .flatMap(descriptor -> descriptor.events().stream())
                .filter(event -> event.name().value().equals(eventName))
                .map(event -> event.displayName())
                .findFirst()
                .orElse("Activity recorded");
    }
}
