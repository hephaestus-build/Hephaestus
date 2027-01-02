package de.tum.cit.aet.hephaestus.reviews.runs.checks.history;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.WorkItems;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.checks.PageReadSnapshot;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.OutcomeVectorDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.feedback.dto.OwnFeedbackRefDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.history.OwnReviewFilter;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.findings.dto.CheckListDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.BoardReviews;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewSummaryQueryService;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckPresentation;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckReaders;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckView;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckViewQuery;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.SourceFreshness;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.history.dto.ProfileReviewDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.history.dto.ProfileReviewDetailDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.trace.OwnItemTraceQueryService;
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
    private final CurrentDeveloperLookup developer;
    private final CheckRepository checks;
    private final CheckViewQuery views;
    private final CheckPresentation presentation;
    private final ReviewSummaryQueryService reviews;
    private final OwnItemTraceQueryService traces;
    private final EvidenceAuthorization authorization;
    private final WorkItems items;

    private static final Comparator<List<CheckView>> OLDEST_FIRST = Comparator.comparing(
                    (List<CheckView> v) -> v.getFirst().review().getCreatedAt())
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
        var rows = checks.forDevelopersSince(
                ws.id(), List.of(account.get()), since == null ? Instant.EPOCH : since, false);
        boolean includeReviewChildren = itemId != null
                && items.kinds(ws.id(), Set.of(itemId)).values().stream()
                        .map(ItemKind::new)
                        .anyMatch(ItemKind::isChange);
        var byReview = new LinkedHashMap<UUID, List<CheckView>>();
        // Narrowing and paging read no source freshness, so only the page's views read it, below.
        views.viewsOnDemand(ws.id(), rows).stream()
                .filter(v -> itemKinds == null
                        || itemKinds.isEmpty()
                        || itemKinds.contains(v.item().kind()))
                .filter(v -> itemId == null
                        || v.check().itemId() == itemId
                        || (includeReviewChildren
                                && new ItemKind(v.item().kind()).common().equals("review")
                                && Long.toString(itemId).equals(v.item().parentId())))
                .filter(v -> groupSlug == null
                        || (v.practice().group() != null
                                && v.practice().group().slug().equals(groupSlug)))
                .forEach(v -> byReview.computeIfAbsent(v.check().reviewId(), id -> new ArrayList<>())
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
                shown.stream().flatMap(v -> v.stream().map(CheckView::check)).toList(),
                SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY);
        var places = checks.placesOnWork(
                ws.id(),
                account.get(),
                shown.stream().map(v -> v.getFirst().review().getId()).toList());
        // The page's references, check rows, freshness and own feedback are each read once for all of its
        // reviews.
        var shownRows = shown.stream().flatMap(List::stream).toList();
        SourceFreshness.prefetch(shownRows);
        var refs = reviews.refs(
                ws.id(), shown.stream().map(v -> v.getFirst().review()).toList(), true);
        var listed = presentation.lists(ws.id(), shownRows, permitted).stream()
                .collect(Collectors.toMap(CheckListDTO::id, Function.identity()));
        var feedback = presentation.ownFeedback(
                ws.id(), shownRows.stream().map(CheckView::check).toList());
        return new PageImpl<>(
                shown.stream()
                        .map(v -> {
                            var review = v.getFirst().review();
                            var place = Objects.requireNonNull(places.get(review.getId()));
                            return new ProfileReviewDTO(
                                    Objects.requireNonNull(refs.get(review.getId())),
                                    v.stream()
                                            .map(r -> Objects.requireNonNull(
                                                    listed.get(r.check().id())))
                                            .toList(),
                                    feedbackOf(v, feedback),
                                    place.position(),
                                    place.total());
                        })
                        .toList(),
                page,
                ordered.size());
    }

    public ProfileReviewDetailDTO get(WorkspaceContext ws, UUID id) {
        long account = developer.currentDeveloperIdElseThrow();
        var review = reviews.require(ws.id(), id);
        if (!BoardReviews.shown(review)) throw new EntityNotFoundException("Review", id.toString());
        var rows = checks.findByWorkspaceIdAndReviewIdOrderByRecordedAtAscIdAsc(ws.id(), id).stream()
                .filter(r -> CheckReaders.isAbout(r, account))
                .toList();
        var facts = rows.stream().map(ReviewCheck::facts).toList();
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

    private static List<OwnFeedbackRefDTO> feedbackOf(List<CheckView> v, Map<UUID, List<OwnFeedbackRefDTO>> feedback) {
        return v.stream()
                .flatMap(r -> feedback.getOrDefault(r.check().id(), List.of()).stream())
                .distinct()
                .toList();
    }
}
