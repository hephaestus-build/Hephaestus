package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.queries.ItemRefDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewSummaryQueryService.Assignment;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewSummaryQueryService.ItemReview;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ItemEventDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.model.Review;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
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
    private final ReviewPracticeRepository assignments;
    private final ReviewItemRepository members;
    private final CheckRepository checks;
    private final ItemReviewRepository ledger;

    public List<ItemReview> history(long ws, long itemId) {
        var history = ledger.reviewsForItem(ws, itemId);
        var checkRows = checks.findOfItemForStaff(ws, itemId);
        if (history.isEmpty()) return List.of();
        var ids = history.stream().map(Review::getId).toList();
        var refusals = members.candidateRefusals(ws, ids, itemId);
        var personal = history.stream()
                .filter(r -> r.getAudience() == ReviewAudience.PERSONAL)
                .map(Review::getId)
                .collect(Collectors.toSet());
        Map<UUID, Map<Long, Assignment>> recorded = new HashMap<>();
        for (var row : assignments.findByWorkspaceIdAndReviewIdInOrderByReviewIdAscPracticeIdAsc(ws, ids)) {
            var id = row.getReviewId();
            var practice = row.getPracticeId();
            var refusal = refusals.getOrDefault(id, Map.of()).get(practice);
            var results = personal.contains(id)
                    ? null
                    : checkRows.stream()
                            .filter(r -> r.getPracticeId() == practice
                                    && r.getReviewId().equals(id))
                            .toList();
            recorded.computeIfAbsent(id, ignored -> new HashMap<>())
                    .put(practice, Assignment.of(row, refusal, results));
        }
        return reviewQuery.forItem(ws, history, recorded);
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

    public Page<ItemEventDTO> events(long workspaceId, long itemId, Pageable page) {
        requireItem(workspaceId, itemId);
        return history.page(workspaceId, itemId, page);
    }
}
