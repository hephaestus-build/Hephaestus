package de.tum.cit.aet.hephaestus.reviews.history;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.OpenableItems;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.queries.ItemRefDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.history.dto.OwnItemEventDTO;
import de.tum.cit.aet.hephaestus.reviews.history.dto.OwnItemReviewDTO;
import de.tum.cit.aet.hephaestus.reviews.history.dto.ReviewRefDTO;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewLiveQueryService;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.RunSummaries;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.PageRequest;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@NamedInterface(name = "run-records", propagate = false)
public class OwnItemReviews {
    private final ItemReviews query;
    private final ReviewSummaryQueryService reviewQuery;
    private final ReviewRepository records;
    private final CurrentDeveloperLookup developer;
    private final IntegrationManifestRegistry manifests;
    private final ReviewLiveQueryService liveReviews;
    private final RunSummaries runs;
    private final ReviewRequestTransactions transactions;
    private final OpenableItems work;

    /** The newest review of the item that the reader is in or requested. */
    @Transactional(propagation = Propagation.NEVER)
    public @Nullable OwnItemReviewDTO latest(long ws, long itemId) {
        var account = developer.currentDeveloperId();
        if (account.isEmpty()) return null;
        var id = transactions.readOfWorkspace(ws, () -> records.latestOwnTraceId(ws, itemId, account.get()));
        if (id.isEmpty()) return null;
        try {
            return own(ws, itemId, id.get());
        } catch (EntityNotFoundException gone) {
            // The review is no longer one the reader may see.
            return null;
        }
    }

    OwnItemReviewDTO own(long ws, long itemId, UUID reviewId) {
        return trace(ws, itemId, reviewId, false).item();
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
        return trace(ws, itemId, reviewId, true);
    }

    private Progress trace(long ws, long itemId, UUID reviewId, boolean withRuns) {
        long account = developer.currentDeveloperIdElseThrow();
        var read = transactions.read(() -> read(ws, itemId, reviewId, account));
        var opening = work.open(ws, account, List.of(itemId));
        var empty = new RunSummaries.Summary(List.of(), List.of());
        if (opening.items().contains(itemId)) {
            var execution = withRuns
                    ? runs.ownSummary(read.review(), account, read.state().involved())
                    : empty;
            if (opening.recheck().contains(itemId)) return new Progress(read.trace(), read.state(), execution, true);
        }
        var review = read.review();
        var receipt = review.getOrigin() == ReviewOrigin.REQUEST && Objects.equals(review.getRequestedById(), account);
        if (!review.getStatus().isTerminal() && !receipt)
            throw new EntityNotFoundException("Review", reviewId.toString());

        // Losing the work also removes its reference inside the review, its version, events and run details.
        var old = read.trace().item();
        var hidden = new ItemRefDTO(old.id(), old.kind(), null, null, ProviderReference.UNAVAILABLE);
        var ref = new ReviewRefDTO(
                reviewId,
                review.getKind(),
                hidden,
                null,
                review.getOrigin(),
                review.getStatus(),
                review.getCreatedAt(),
                review.getCompletedAt(),
                null);
        var state = review.getStatus().isTerminal()
                ? read.state()
                : new ReviewLiveQueryService.OwnState(read.state().live().statusOnly(), false);
        return new Progress(new OwnItemReviewDTO(hidden, ref, List.of()), state, empty, false);
    }

    @NamedInterface(name = "run-records", propagate = false)
    public record Progress(
            OwnItemReviewDTO item,
            ReviewLiveQueryService.OwnState state,
            RunSummaries.Summary execution,
            boolean open) {}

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
                                : List.of()));
    }

    private String displayName(String kind, String eventName) {
        if (eventName.equals(EventType.CLOSED_ISSUE_EDITED.wire())) return "Linked issue edited";
        return manifests.kind(new ItemKind(kind)).stream()
                .flatMap(declared -> declared.events().entrySet().stream())
                .filter(event -> event.getKey().wire().equals(eventName))
                .map(event -> event.getValue().label())
                .findFirst()
                .orElse("Activity recorded");
    }
}
