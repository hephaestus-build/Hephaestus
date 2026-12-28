package de.tum.cit.aet.hephaestus.reviews.profile;

import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.feedback.dto.OwnFeedbackRefDTO;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.profile.dto.ProfileReviewDTO;
import de.tum.cit.aet.hephaestus.reviews.profile.dto.ProfileReviewDetailDTO;
import de.tum.cit.aet.hephaestus.reviews.result.PageReadSnapshot;
import de.tum.cit.aet.hephaestus.reviews.result.ResultPresentation;
import de.tum.cit.aet.hephaestus.reviews.result.ResultQueries.PlaceOnWork;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.result.ResultView;
import de.tum.cit.aet.hephaestus.reviews.result.ResultViewQuery;
import de.tum.cit.aet.hephaestus.reviews.result.SourceFreshness;
import de.tum.cit.aet.hephaestus.reviews.result.dto.ResultListDTO;
import de.tum.cit.aet.hephaestus.reviews.review.BoardAudience;
import de.tum.cit.aet.hephaestus.reviews.review.ReusedResultQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewLiveQueryService;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewSummaryQueryService;
import de.tum.cit.aet.hephaestus.reviews.review.dto.OutcomeVectorDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.trace.OwnItemTraceQueryService;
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
    private final ReviewLiveQueryService live;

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
        var personal = results.forDevelopersSince(
                ws.id(), List.of(account.get()), since == null ? Instant.EPOCH : since, false);
        var work = itemId == null ? List.<Result>of() : live.workHistory(ws.id(), account.get(), itemId);
        var rows = work.isEmpty()
                ? personal
                : Stream.concat(
                                personal.stream(),
                                work.stream()
                                        .map(Result::facts)
                                        .filter(row -> since == null
                                                || !row.recordedAt().isBefore(since)))
                        .toList();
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
        var places = work.isEmpty()
                ? results.placesOnWork(
                        ws.id(),
                        account.get(),
                        shown.stream().map(v -> v.getFirst().review().getId()).toList())
                : placesIncludingWork(byReview);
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

    private static Map<UUID, PlaceOnWork> placesIncludingWork(Map<UUID, List<ResultView>> byReview) {
        var places = new LinkedHashMap<UUID, PlaceOnWork>();
        var grouped = byReview.values().stream()
                .collect(Collectors.groupingBy(rows -> rows.getFirst().review().getItemId()));
        for (var history : grouped.values()) {
            history.sort(OLDEST_FIRST);
            int position = 0;
            for (var group : history)
                places.put(group.getFirst().review().getId(), new PlaceOnWork(++position, history.size()));
        }
        return places;
    }

    public ProfileReviewDetailDTO get(WorkspaceContext ws, UUID id) {
        long account = developer.currentDeveloperIdElseThrow();
        var review = reviews.require(ws.id(), id);
        if (!BoardAudience.shown(review)) throw new EntityNotFoundException("Review", id.toString());
        // A reused result keeps the id of the review that recorded it, so this review's list adds what it reused.
        var personal = Stream.concat(
                        results.findByWorkspaceIdAndReviewIdOrderByRecordedAtAscIdAsc(ws.id(), id).stream(),
                        reusedResults.of(ws.id(), id).stream())
                .filter(r -> Objects.equals(r.getDeveloperId(), account));
        var rows = Stream.concat(personal, live.workResults(ws.id(), review, review.getItemId(), account).stream())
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
