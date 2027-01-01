package de.tum.cit.aet.hephaestus.reviews.triggers.schedule;

import de.tum.cit.aet.hephaestus.context.entities.items.contract.WorkItems;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewBatchScopeQuery {
    private final WorkItems items;
    private final ReviewBatchTargetRepository targets;

    public List<Long> select(long ws, String kind, Instant from, Instant to, int limit) {
        // A board is reviewed only when a member asks (ADR 0167 decision 1).
        var requested = new ItemKind(kind);
        if (requested.isCapturedWork() || requested.isRepository()) return List.of();
        return items.scopeItems(ws, kind, from, to, limit);
    }

    public List<Long> next(long ws, UUID batch, @Nullable Long cursor, int limit) {
        return targets
                .findByWorkspaceIdAndBatchIdAndItemIdGreaterThanOrderByItemIdAsc(
                        ws, batch, cursor == null ? 0 : cursor, PageRequest.of(0, limit))
                .stream()
                .map(ReviewBatchTarget::getItemId)
                .toList();
    }
}
