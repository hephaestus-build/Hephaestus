package de.tum.cit.aet.hephaestus.reviews.profile;

import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.feedback.dto.OwnFeedbackRefDTO;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.profile.dto.OwnWorkFeedbackLinkDTO;
import de.tum.cit.aet.hephaestus.reviews.profile.dto.ProfileReviewDTO;
import de.tum.cit.aet.hephaestus.reviews.profile.dto.ProfileReviewDetailDTO;
import de.tum.cit.aet.hephaestus.reviews.result.PageReadSnapshot;
import de.tum.cit.aet.hephaestus.reviews.result.ResultPresentation;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.result.ResultView;
import de.tum.cit.aet.hephaestus.reviews.result.ResultViewQuery;
import de.tum.cit.aet.hephaestus.reviews.result.SourceFreshness;
import de.tum.cit.aet.hephaestus.reviews.result.dto.ResultListDTO;
import de.tum.cit.aet.hephaestus.reviews.review.BoardAudience;
import de.tum.cit.aet.hephaestus.reviews.review.ReusedResultQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewSummaryQueryService;
import de.tum.cit.aet.hephaestus.reviews.review.dto.OutcomeVectorDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.trace.OwnItemTraceQueryService;
import de.tum.cit.aet.hephaestus.work.contract.ItemOrigins;
import de.tum.cit.aet.hephaestus.work.contract.WorkItems;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class PracticeProfileReviewService {
    private final ReusedResultQuery reusedResults;
    private final CurrentDeveloperLookup developer;
    private final ResultRepository results;
    private final ResultViewQuery views;
    private final ResultPresentation presentation;
    private final ReviewSummaryQueryService reviews;
    private final OwnItemTraceQueryService traces;
    private final EvidenceAuthorization authorization;
    private final WorkItems items;
    private final ItemOrigins origins;

    private static final Comparator<List<ResultView>> OLDEST_FIRST = Comparator.comparing(
                    (List<ResultView> v) -> v.getFirst().review().getCreatedAt())
            .thenComparing(v -> v.getFirst().review().getId().toString());

    /**
     * The reader's reviews, narrowed by kinds of work, one work, a group, statuses and a start time,
     * newest first or oldest first. Every narrowing applies before paging, so a page never comes back
     * short of reviews that a later page would have had. Each review's place on its work counts every
     * review of the work in the database, so a narrowed list still says which review is a work's
     * latest without reading the reader's whole history.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = PageReadSnapshot.TIMEOUT_SECONDS)
    public Page<ProfileReviewDTO> list(WorkspaceContext ws, OwnReviewFilter filter, Pageable page) {
        var itemKinds = filter.itemKinds();
        var itemId = filter.itemId();
        var groupSlug = filter.groupSlug();
        var statuses = filter.statuses();
        var since = filter.since();
        var account = developer.currentDeveloperId();
        if (account.isEmpty()) return Page.empty(page);
        var rows = results.forDevelopersSince(
                ws.id(), List.of(account.get()), since == null ? Instant.EPOCH : since, false);
        boolean includeReviewChildren = itemId != null
                && "scm.pull_request"
                        .equals(items.kinds(ws.id(), Set.of(itemId)).get(itemId));
        var byReview = new LinkedHashMap<UUID, List<ResultView>>();
        // Narrowing and paging read no source freshness, so only the page's views read it, below.
        views.viewsOnDemand(ws.id(), rows).stream()
                .filter(v -> itemKinds == null
                        || itemKinds.isEmpty()
                        || itemKinds.contains(v.item().kind()))
                .filter(v -> itemId == null
                        || v.result().itemId() == itemId
                        || (includeReviewChildren
                                && v.item().kind().equals("scm.pull_request_review")
                                && Long.toString(itemId).equals(v.item().parentId())))
                .filter(v -> groupSlug == null
                        || (v.practice().group() != null
                                && v.practice().group().slug().equals(groupSlug)))
                .forEach(v -> byReview.computeIfAbsent(v.result().reviewId(), id -> new ArrayList<>())
                        .add(v));
        var ordered = byReview.values().stream()
                .filter(v -> statuses == null
                        || statuses.isEmpty()
                        || statuses.contains(v.getFirst().review().getStatus()))
                .sorted(filter.oldestFirst() ? OLDEST_FIRST : OLDEST_FIRST.reversed())
                .toList();
        var shown = ordered.stream()
                .skip(page.getOffset())
                .limit(page.getPageSize())
                .toList();
        // Only the page's own rows pass the source checks and only its works are counted.
        var permitted = authorization.permitsAll(
                ws.id(),
                shown.stream().flatMap(v -> v.stream().map(ResultView::result)).toList(),
                SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY);
        var places = results.placesOnWork(
                ws.id(),
                account.get(),
                shown.stream().map(v -> v.getFirst().review().getId()).toList());
        // The page's references, observation rows, freshness and own feedback are each read once for all of its
        // reviews.
        var shownRows = shown.stream().flatMap(List::stream).toList();
        SourceFreshness.prefetch(shownRows);
        var refs = reviews.refs(
                ws.id(), shown.stream().map(v -> v.getFirst().review()).toList(), true);
        var listed = presentation.lists(ws.id(), shownRows, permitted).stream()
                .collect(Collectors.toMap(ResultListDTO::id, Function.identity()));
        var feedback = presentation.ownFeedback(
                ws.id(), shownRows.stream().map(ResultView::result).toList());
        return new PageImpl<>(
                shown.stream()
                        .map(v -> {
                            var review = v.getFirst().review();
                            var place = Objects.requireNonNull(places.get(review.getId()));
                            return new ProfileReviewDTO(
                                    Objects.requireNonNull(refs.get(review.getId())),
                                    v.stream()
                                            .map(r -> Objects.requireNonNull(
                                                    listed.get(r.result().id())))
                                            .toList(),
                                    feedbackOf(v, feedback),
                                    place.position(),
                                    place.total());
                        })
                        .toList(),
                page,
                ordered.size());
    }

    /** A link is present only for work on which feedback reached this reader. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = PageReadSnapshot.TIMEOUT_SECONDS)
    public List<OwnWorkFeedbackLinkDTO> feedbackLinks(WorkspaceContext workspace, Set<Long> sourceIds) {
        var account = developer.currentDeveloperId();
        if (account.isEmpty() || sourceIds.isEmpty()) return List.of();
        long workspaceId = workspace.id();
        var rows = results.forDevelopersSince(workspaceId, List.of(account.get()), Instant.EPOCH, false);
        var itemIds = rows.stream().map(result -> result.itemId()).collect(Collectors.toSet());
        if (itemIds.isEmpty()) return List.of();
        var stored = items.items(workspaceId, itemIds);
        var parentIds = stored.stream()
                .filter(item -> item.kind().equals("scm.pull_request_review"))
                .map(WorkItems.Stored::parentId)
                .filter(Objects::nonNull)
                .filter(id -> !itemIds.contains(id))
                .collect(Collectors.toSet());
        var activityKinds = origins.activityKinds();
        var work = Stream.concat(stored.stream(), items.items(workspaceId, parentIds).stream())
                .filter(item -> item.removedAt() == null
                        && item.sourceId() != null
                        && sourceIds.contains(item.sourceId())
                        && activityKinds.contains(item.kind()))
                .collect(Collectors.toMap(WorkItems.Stored::id, Function.identity()));
        if (work.isEmpty()) return List.of();

        var parents = stored.stream()
                .filter(item -> item.kind().equals("scm.pull_request_review")
                        && item.parentId() != null
                        && work.containsKey(item.parentId()))
                .collect(Collectors.toMap(WorkItems.Stored::id, item -> Objects.requireNonNull(item.parentId())));
        var candidates = rows.stream()
                .filter(result -> work.containsKey(result.itemId()) || parents.containsKey(result.itemId()))
                .toList();
        var feedback = presentation.ownFeedback(workspaceId, candidates);
        return candidates.stream()
                .filter(result -> feedback.getOrDefault(result.id(), List.of()).stream()
                        .anyMatch(note -> note.state() == FeedbackState.DELIVERED
                                || (note.deliveredAt() != null
                                        && note.destination() == FeedbackDestination.ON_WORK
                                        && (note.state() == FeedbackState.UNCONFIRMED
                                                || note.state() == FeedbackState.FAILED))))
                .map(result -> work.get(parents.getOrDefault(result.itemId(), result.itemId())))
                .map(item ->
                        new OwnWorkFeedbackLinkDTO(Objects.requireNonNull(item.sourceId()), Long.toString(item.id())))
                .distinct()
                .toList();
    }

    public ProfileReviewDetailDTO get(WorkspaceContext ws, UUID id) {
        long account = developer.currentDeveloperIdElseThrow();
        var review = reviews.require(ws.id(), id);
        if (!BoardAudience.shown(review)) throw new EntityNotFoundException("Review", id.toString());
        // A reused result keeps the id of the review that recorded it, so this review's list adds what it reused.
        var rows = Stream.concat(
                        results.findByWorkspaceIdAndReviewIdOrderByRecordedAtAscIdAsc(ws.id(), id).stream(),
                        reusedResults.of(ws.id(), id).stream())
                .filter(r -> Objects.equals(r.getDeveloperId(), account))
                .toList();
        var facts = rows.stream().map(Result::facts).toList();
        var permitted = authorization.permitsAll(ws.id(), facts, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY);
        var projected = views.views(ws.id(), facts);
        var trace = traces.own(
                ws.id(), rows.isEmpty() ? review.getItemId() : rows.getFirst().getItemId(), id);
        var counts = ReviewSummaryQueryService.counts(rows);
        return new ProfileReviewDetailDTO(
                trace.review(),
                presentation.lists(ws.id(), projected, permitted),
                feedbackOf(projected, presentation.ownFeedback(ws.id(), facts)),
                trace,
                new OutcomeVectorDTO(counts.met(), counts.notMet(), counts.doesNotApply(), counts.couldNotDetermine()));
    }

    private static List<OwnFeedbackRefDTO> feedbackOf(List<ResultView> v, Map<UUID, List<OwnFeedbackRefDTO>> feedback) {
        return v.stream()
                .flatMap(r -> feedback.getOrDefault(r.result().id(), List.of()).stream())
                .distinct()
                .toList();
    }
}
