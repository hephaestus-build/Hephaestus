package de.tum.cit.aet.hephaestus.reviews.trace;

import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackModeQuery;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries.PracticeFacts;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries.PracticeVersionFacts;
import de.tum.cit.aet.hephaestus.practices.version.ReviewOn;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPracticeRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewSummaryQueryService;
import de.tum.cit.aet.hephaestus.reviews.review.TeamContent;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ItemEventDTO;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewPractice;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ItemTraceDTO;
import de.tum.cit.aet.hephaestus.work.api.ItemRefDTO;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ItemTraceQueryService {
    private final ProductReferenceQuery references;
    private final ReviewSummaryQueryService reviewQuery;
    private final ReviewPracticeRepository assignments;
    private final ReviewItemRepository members;
    private final ResultRepository results;
    private final ReviewPracticeQueries practices;
    private final FeedbackModeQuery feedbackModes;
    private final JsonMapper json;
    private final ItemTraceRepository ledger;

    public ItemTraceDTO trace(long ws, long itemId, long readerAccountId) {
        var item = requireItem(ws, itemId);
        var history = reviewsForItem(ws, itemId, readerAccountId);
        // The trace leaves team reviews out, so it reads no team's results.
        var resultRows = results.findOfItemForStaff(
                ws, itemId, TeamContent.NONE.teamsParameter(), TeamContent.NONE.endedReviewsParameter());
        var practiceRows = practices.inUseForKind(ws, new ItemKind(item.kind()));
        // Each review's assignments, the versions they pinned and each review's reference are read once for the trace.
        Map<UUID, Map<Long, ReviewPractice>> assignedByReview = new HashMap<>();
        if (!history.isEmpty())
            assignments
                    .findByWorkspaceIdAndReviewIdInOrderByReviewIdAscPracticeIdAsc(
                            ws, history.stream().map(Review::getId).toList())
                    .forEach(row -> assignedByReview
                            .computeIfAbsent(row.getReviewId(), ignored -> new HashMap<>())
                            .put(row.getPracticeId(), row));
        var versionIds = assignedByReview.values().stream()
                .flatMap(byPractice -> byPractice.values().stream())
                .map(ReviewPractice::getPracticeVersionId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        var versionById = practices.versions(ws, versionIds);
        var refusals = members.candidateRefusals(
                ws, history.stream().map(Review::getId).toList(), itemId);
        var refs = reviewQuery.refs(ws, history, false);
        var modes = feedbackModes.effectiveModes(
                ws, practiceRows.stream().map(PracticeFacts::id).toList());
        var trace = practiceRows.stream()
                .map(p -> {
                    Review review = history.stream()
                            .filter(r -> assignedByReview
                                    .getOrDefault(r.getId(), Map.of())
                                    .containsKey(p.id()))
                            .findFirst()
                            .orElse(null);
                    var assigned = review == null
                            ? null
                            : assignedByReview
                                    .getOrDefault(review.getId(), Map.of())
                                    .get(p.id());
                    if (review != null && assigned == null) return null;
                    var version = assigned == null
                            ? p.current()
                            : PracticeVersionFacts.pinned(versionById, p.id(), assigned.getPracticeVersionId());
                    var raw = version == null ? null : version.definition();
                    boolean known = raw != null
                            && raw.has("about")
                            && raw.path("reviewOn").isObject();
                    var reviewOn = raw != null && raw.path("reviewOn").isObject()
                            ? json.convertValue(raw.path("reviewOn"), ReviewOn.class)
                            : new ReviewOn(List.of(), Map.of());
                    var about = raw != null && raw.path("about").isString()
                            ? json.convertValue(raw.path("about"), AboutRole.class)
                            : null;
                    return PracticeTraceDeriver.derive(new TraceInputs(
                            p.slug(),
                            reviewOn,
                            about,
                            known,
                            modes.getOrDefault(p.id(), FeedbackMode.OFF),
                            review == null ? null : refs.get(review.getId()),
                            review == null ? null : review.getAudience(),
                            assigned,
                            // The refusal of an observation is a part of what a review found.
                            review == null || review.getAudience() == ReviewAudience.PERSONAL
                                    ? null
                                    : refusals.getOrDefault(review.getId(), Map.of())
                                            .get(p.id()),
                            review == null || review.getAudience() == ReviewAudience.PERSONAL
                                    ? null
                                    : resultRows.stream()
                                            .filter(r -> r.getPracticeId() == p.id()
                                                    && r.getReviewId().equals(review.getId()))
                                            .toList()));
                })
                .filter(Objects::nonNull)
                .toList();
        return new ItemTraceDTO(
                item,
                events(ws, itemId, PageRequest.ofSize(100)).getContent(),
                history.stream()
                        .map(r -> Objects.requireNonNull(refs.get(r.getId())))
                        .toList(),
                trace);
    }

    /**
     * The item as today's item routes show it: a team's item and a member's captured work read as unknown (ADR 0167
     * decision 3).
     */
    public ItemRefDTO requireItem(long ws, long itemId) {
        var item = references.items(ws, List.of(itemId)).get(itemId);
        if (item == null || new ItemKind(item.kind()).isSubmittedWork())
            throw new EntityNotFoundException("Item", Long.toString(itemId));
        return item;
    }

    public List<Review> reviewsForItem(long workspaceId, long itemId, long readerAccountId) {
        return ledger.reviewsForItem(workspaceId, itemId, readerAccountId);
    }

    public Page<ItemEventDTO> events(long workspaceId, long itemId, Pageable page) {
        requireItem(workspaceId, itemId);
        return ledger.events(workspaceId, itemId, page)
                .map(row -> new ItemEventDTO(
                        row.getId(),
                        Long.toString(itemId),
                        row.getName(),
                        row.getItemVersion(),
                        row.getOccurredAt(),
                        row.getFoundBy(),
                        ItemEventDTO.stateShownToStaff(row.getState(), row.getReason()),
                        ItemEventDTO.shownToStaff(row.getReason()),
                        row.getDecidedAt(),
                        row.getReviewId()));
    }
}
