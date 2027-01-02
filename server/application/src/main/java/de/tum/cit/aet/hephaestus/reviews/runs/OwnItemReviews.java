package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.queries.ItemRefDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.findings.dto.CheckListDTO;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckPresentation;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckReaders;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckViewQuery;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.OwnItemEventDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.OwnItemReviewDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.model.Review;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewKind;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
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
    private final CheckViewQuery views;
    private final CheckPresentation presentation;
    private final CurrentDeveloperLookup developer;
    private final EvidenceAuthorization authorization;
    private final IntegrationManifestRegistry manifests;
    private final ReviewLiveQueryService liveReviews;
    private final RunSummaries runs;
    private final ReviewRequestTransactions transactions;

    /** A request receipt is visible before a first check. It does not enter the list of checks. */
    @Transactional(readOnly = true)
    public @Nullable OwnItemReviewDTO latest(long ws, long itemId) {
        var id = developer.currentDeveloperId().flatMap(account -> checks.latestOwnTraceId(ws, itemId, account));
        if (id.isEmpty()) return null;
        try {
            return ownTrace(ws, itemId, id.get());
        } catch (EntityNotFoundException gone) {
            // The review is no longer one the reader may see.
            return null;
        }
    }

    @Transactional(readOnly = true)
    public OwnItemReviewDTO own(long ws, long itemId, UUID reviewId) {
        return ownTrace(ws, itemId, reviewId);
    }

    private OwnItemReviewDTO ownTrace(long ws, long itemId, UUID reviewId) {
        var item = query.requireItem(ws, itemId);
        var review = reviewQuery.require(ws, reviewId);
        if (!BoardReviews.shown(review)) throw new EntityNotFoundException("Review", reviewId.toString());
        long account = developer.currentDeveloperIdElseThrow();
        var found = found(ws, itemId, reviewId, account);
        boolean requested = review.getKind() == ReviewKind.ITEM
                && review.getOrigin() == ReviewOrigin.REQUEST
                && Objects.equals(review.getRequestedById(), account)
                && review.getItemId() == itemId;
        // The list of the developer's reviews shows a review with a hidden check, so it opens here too, without words.
        if (found.isEmpty() && !requested) throw new EntityNotFoundException("Review", reviewId.toString());
        return trace(ws, itemId, item, review, found);
    }

    public Progress followed(long ws, UUID reviewId) {
        return followed(ws, reviewQuery.require(ws, reviewId).getItemId(), reviewId);
    }

    private record Followed(
            ItemRefDTO item, Review review, ReviewLiveQueryService.OwnState state, OwnItemReviewDTO trace) {}

    /**
     * The trace with the progress of its review. It also opens for the person of a practice that has no check yet. The
     * runs are read in a transaction of their own. The one of the trace ends first, so that a page holds one connection.
     */
    public Progress followed(long ws, long itemId, UUID reviewId) {
        long account = developer.currentDeveloperIdElseThrow();
        var read = transactions.read(() -> readFollowed(ws, itemId, reviewId, account));
        var trace = read.trace();
        var execution = runs.ownSummary(
                read.review(),
                account,
                read.state().practices(),
                trace.checks().stream().map(CheckListDTO::id).collect(Collectors.toSet()));
        return new Progress(trace, read.state(), execution);
    }

    @NamedInterface(name = "run-records", propagate = false)
    public record Progress(
            OwnItemReviewDTO item, ReviewLiveQueryService.OwnState state, RunSummaries.Summary execution) {}

    private Followed readFollowed(long ws, long itemId, UUID reviewId, long account) {
        var item = query.requireItem(ws, itemId);
        var state = liveReviews.requireOwn(ws, itemId, reviewId, account);
        var review = reviewQuery.require(ws, reviewId);
        var trace = state.practices().isEmpty()
                ? new OwnItemReviewDTO(item, reviewQuery.ownRef(review), List.of(), List.of())
                : trace(
                        ws,
                        itemId,
                        item,
                        review,
                        checks.ownItemAnswers(
                                ws, reviewId, itemId, account, state.practices().toArray(Long[]::new)));
        return new Followed(item, review, state, trace);
    }

    private List<ReviewCheck> found(long ws, long itemId, UUID reviewId, long account) {
        return checks.findByWorkspaceIdAndReviewIdOrderByRecordedAtAscIdAsc(ws, reviewId).stream()
                .filter(r -> CheckReaders.isAbout(r, account) && r.getItemId() == itemId)
                .toList();
    }

    private OwnItemReviewDTO trace(long ws, long itemId, ItemRefDTO item, Review review, List<ReviewCheck> found) {
        var permitted = authorization.permitsAll(
                ws, found.stream().map(ReviewCheck::facts).toList(), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY);
        var visible = found.stream().filter(r -> permitted.contains(r.getId())).toList();
        return new OwnItemReviewDTO(
                item,
                reviewQuery.ownRef(review),
                visible.isEmpty()
                        ? List.of()
                        : query.events(ws, itemId, PageRequest.ofSize(100)).stream()
                                .map(e -> new OwnItemEventDTO(
                                        e.name(), displayName(item.kind(), e.name()), e.occurredAt()))
                                .toList(),
                presentation.lists(
                        ws,
                        views.views(ws, visible.stream().map(ReviewCheck::facts).toList()),
                        permitted));
    }

    private String displayName(String kind, String eventName) {
        return manifests.kind(new ItemKind(kind)).stream()
                .flatMap(declared -> declared.events().entrySet().stream())
                .filter(event -> event.getKey().wire().equals(eventName))
                .map(event -> event.getValue().label())
                .findFirst()
                .orElse("Activity recorded");
    }
}
