package de.tum.cit.aet.hephaestus.reviews.trace;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.ItemEventState;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewStarts;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ItemEventDTO;
import de.tum.cit.aet.hephaestus.work.contract.WorkEvents;
import de.tum.cit.aet.hephaestus.work.spi.FoundBy;
import de.tum.cit.aet.hephaestus.work.spi.ReviewRequestReason;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ReviewEventHistory {
    private final ReviewStarts starts;
    private final OwnerScope owners;
    private final WorkEvents work;
    private final ItemTraceRepository ledger;

    public Page<ItemEventDTO> page(long workspaceId, long itemId, Pageable page) {
        var history = work.history(workspaceId, itemId, page.getPageNumber(), page.getPageSize());
        return new PageImpl<>(show(workspaceId, history.events()), page, history.total());
    }

    public Map<UUID, ItemEventDTO> references(long workspaceId, List<UUID> ids) {
        return show(workspaceId, work.events(workspaceId, ids)).stream()
                .collect(Collectors.toMap(ItemEventDTO::id, Function.identity()));
    }

    private List<ItemEventDTO> show(long workspaceId, List<WorkEvents.Recorded> events) {
        if (events.isEmpty()) return List.of();
        owners.ofWorkspaceJob(workspaceId);
        var decisions = ledger
                .decisions(
                        workspaceId,
                        events.stream().map(WorkEvents.Recorded::id).toList())
                .stream()
                .collect(Collectors.toMap(ItemTraceRepository.EventRow::getId, Function.identity()));
        return events.stream()
                .map(event -> shown(event, decisions.get(event.id())))
                .toList();
    }

    private ItemEventDTO shown(WorkEvents.Recorded event, ItemTraceRepository.@Nullable EventRow row) {
        // The event commits before its publication opens the review occasion.
        if (row == null || row.getItemId() != event.itemId())
            return new ItemEventDTO(
                    event.id(),
                    Long.toString(event.itemId()),
                    event.name(),
                    event.itemVersion(),
                    event.occurredAt(),
                    FoundBy.valueOf(event.foundBy()),
                    ItemEventState.RECORDED,
                    null,
                    null,
                    null,
                    null);
        var reason = row.getReason();
        var state = ItemEventDTO.stateShownToStaff(row.getState(), reason);
        var shown = ItemEventDTO.shownToStaff(reason);
        boolean visible = !state.isTerminal() && reason == shown;
        var retry = row.getWakeRetryAt();
        if (visible && retry != null) {
            state = ItemEventState.WAITING;
            if (row.getUnavailable()) shown = ReviewRequestReason.SOURCE_UNAVAILABLE;
        } else if (visible && starts.enabled()) {
            retry = event.itemVersion() == null ? event.pinDueAt() : row.getRetryAt();
        }
        return new ItemEventDTO(
                event.id(),
                Long.toString(event.itemId()),
                event.name(),
                event.itemVersion(),
                event.occurredAt(),
                FoundBy.valueOf(event.foundBy()),
                state,
                shown,
                row.getDecidedAt(),
                visible ? retry : null,
                row.getReviewId());
    }
}
