package de.tum.cit.aet.hephaestus.reviews.trace;

import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.ResultPresentation;
import de.tum.cit.aet.hephaestus.reviews.result.ResultReaders;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.result.ResultViewQuery;
import de.tum.cit.aet.hephaestus.reviews.result.dto.ResultListDTO;
import de.tum.cit.aet.hephaestus.reviews.review.BoardAudience;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewLiveQueryService;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewSummaryQueryService;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.runtime.RunHistory;
import de.tum.cit.aet.hephaestus.reviews.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.FollowedItemTraceDTO;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.OwnItemEventDTO;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.OwnItemTraceDTO;
import de.tum.cit.aet.hephaestus.work.api.ItemRefDTO;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class OwnItemTraceQueryService {
    private final ItemTraceQueryService query;
    private final ReviewSummaryQueryService reviewQuery;
    private final ResultRepository results;
    private final ResultViewQuery views;
    private final ResultPresentation presentation;
    private final CurrentDeveloperLookup developer;
    private final EvidenceAuthorization authorization;
    private final ItemDescriptorRegistry itemOptions;
    private final ReviewLiveQueryService liveReviews;
    private final RunHistory history;

    /** A request receipt is visible before a first observation. It does not enter the list of observations. */
    public @Nullable OwnItemTraceDTO latest(long ws, long itemId) {
        var id = developer.currentDeveloperId().flatMap(account -> results.latestOwnTraceId(ws, itemId, account));
        if (id.isEmpty()) return null;
        try {
            return own(ws, itemId, id.get());
        } catch (EntityNotFoundException gone) {
            // The review is no longer one the reader may see.
            return null;
        }
    }

    public OwnItemTraceDTO own(long ws, long itemId, UUID reviewId) {
        var item = query.requireItem(ws, itemId);
        var review = reviewQuery.require(ws, reviewId);
        if (!BoardAudience.shown(review)) throw new EntityNotFoundException("Review", reviewId.toString());
        long account = developer.currentDeveloperIdElseThrow();
        var found = found(ws, itemId, reviewId, account);
        boolean requested = review.getKind() == ReviewKind.ITEM
                && review.getOrigin() == ReviewOrigin.REQUEST
                && Objects.equals(review.getRequestedById(), account)
                && review.getItemId() == itemId;
        // The list of the developer's reviews shows a review with a hidden result, so it opens here too, without words.
        if (found.isEmpty() && !requested) throw new EntityNotFoundException("Review", reviewId.toString());
        return trace(ws, itemId, item, review, found);
    }

    public FollowedItemTraceDTO followed(long ws, UUID reviewId) {
        return followed(ws, reviewQuery.require(ws, reviewId).getItemId(), reviewId);
    }

    /** The trace with the progress of its review. It also opens for the person of a practice that has no result yet. */
    public FollowedItemTraceDTO followed(long ws, long itemId, UUID reviewId) {
        var item = query.requireItem(ws, itemId);
        long account = developer.currentDeveloperIdElseThrow();
        var state = liveReviews.requireOwn(ws, itemId, reviewId, account);
        var live = state.live();
        var review = reviewQuery.require(ws, reviewId);
        var trace = state.practices().isEmpty()
                ? new OwnItemTraceDTO(item, reviewQuery.ownRef(review), List.of(), List.of())
                : trace(
                        ws,
                        itemId,
                        item,
                        review,
                        results.ownItemAnswers(
                                ws, reviewId, itemId, account, state.practices().toArray(Long[]::new)));
        var execution = history.ownSummary(
                review,
                account,
                state.practices(),
                trace.results().stream().map(ResultListDTO::id).collect(Collectors.toSet()));
        return new FollowedItemTraceDTO(
                item, trace.review(), trace.events(), trace.results(), live, execution.runs(), execution.outcomes());
    }

    private List<Result> found(long ws, long itemId, UUID reviewId, long account) {
        return results.findByWorkspaceIdAndReviewIdOrderByRecordedAtAscIdAsc(ws, reviewId).stream()
                .filter(r -> ResultReaders.isAbout(r, account) && r.getItemId() == itemId)
                .toList();
    }

    private OwnItemTraceDTO trace(long ws, long itemId, ItemRefDTO item, Review review, List<Result> found) {
        var permitted = authorization.permitsAll(
                ws, found.stream().map(Result::facts).toList(), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY);
        var visible = found.stream().filter(r -> permitted.contains(r.getId())).toList();
        return new OwnItemTraceDTO(
                item,
                reviewQuery.ownRef(review),
                visible.isEmpty()
                        ? List.of()
                        : query.events(ws, itemId, PageRequest.ofSize(100)).stream()
                                .map(e -> new OwnItemEventDTO(
                                        e.name(), displayName(item.kind(), e.name()), e.occurredAt()))
                                .toList(),
                presentation.lists(
                        ws, views.views(ws, visible.stream().map(Result::facts).toList()), permitted));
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
