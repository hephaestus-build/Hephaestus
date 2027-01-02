package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.context.entities.items.contract.WorkEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.FoundBy;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.requests.ReviewStarts;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ItemEventDTO;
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
    private final ItemReviewRepository ledger;

    /** @param trueReasons only for an admin of the workspace who can open the work */
    public Page<ItemEventDTO> page(long workspaceId, long itemId, Pageable page, boolean trueReasons) {
        var history = work.history(workspaceId, itemId, page.getPageNumber(), page.getPageSize());
        return new PageImpl<>(show(workspaceId, history.events(), trueReasons), page, history.total());
    }

    /** For reviews and lists of them, which do not ask whether the reader can open each work. They get no reason. */
    public Map<UUID, ItemEventDTO> references(long workspaceId, List<UUID> ids) {
        return show(workspaceId, work.events(workspaceId, ids), false).stream()
                .collect(Collectors.toMap(ItemEventDTO::id, Function.identity()));
    }

    private List<ItemEventDTO> show(long workspaceId, List<WorkEvents.Recorded> events, boolean trueReasons) {
        if (events.isEmpty()) return List.of();
        owners.ofWorkspaceJob(workspaceId);
        var decisions = ledger
                .decisions(
                        workspaceId,
                        events.stream().map(WorkEvents.Recorded::id).toList())
                .stream()
                .collect(Collectors.toMap(ItemReviewRepository.EventRow::getId, Function.identity()));
        return events.stream()
                .map(event -> shown(event, decisions.get(event.id()), trueReasons))
                .toList();
    }

    private ItemEventDTO shown(
            WorkEvents.Recorded event, ItemReviewRepository.@Nullable EventRow row, boolean trueReasons) {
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
        var state = row.getState();
        boolean open = !state.isTerminal();
        var retry = starts.enabled() ? (event.itemVersion() == null ? event.pinDueAt() : row.getRetryAt()) : null;
        if (open && row.getUnavailable()) {
            state = ItemEventState.WAITING;
            reason = ReviewRequestReason.SOURCE_UNAVAILABLE;
            retry = row.getRetryAt();
        }
        return new ItemEventDTO(
                event.id(),
                Long.toString(event.itemId()),
                event.name(),
                event.itemVersion(),
                event.occurredAt(),
                FoundBy.valueOf(event.foundBy()),
                state,
                trueReasons ? reason : null,
                row.getDecidedAt(),
                open ? retry : null,
                row.getReviewId());
    }
}
