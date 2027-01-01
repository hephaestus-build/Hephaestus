package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item;

import de.tum.cit.aet.hephaestus.context.access.scm.ScmItemAccess;
import de.tum.cit.aet.hephaestus.context.access.scm.ScmRepositoryAccess;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemMergeTimeQuery;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Retained item identities scope actual provider merge facts without preparing a new capture. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ScmItemMergeTimeQuery implements ItemMergeTimeQuery {
    private final ScmItemAccess items;
    private final ScmItemRows rows;
    private final ScmRepositoryAccess access;

    @Override
    @Transactional(readOnly = true)
    public Map<Long, Instant> mergedAt(long workspaceId, List<ItemRef> refs) {
        if (workspaceId <= 0 || refs.stream().anyMatch(ref -> ref.workspaceId() != workspaceId))
            throw new ItemCaptureException(
                    ItemCaptureCode.ITEM_NOT_VISIBLE, "Item does not belong to the requested workspace");
        var supported = refs.stream()
                .filter(ref -> ref.kind().isChange() || ref.kind().equals(ScmItemEvents.PULL_REQUEST_REVIEW))
                .distinct()
                .toList();
        if (supported.isEmpty()) return Map.of();
        items.requireAll(workspaceId, supported);
        // An item without an active connection, or whose rows no longer agree with it, keeps an unknown merge time. A
        // missing fact about one item is not a fact about the others, and a reader such as the timing route would
        // otherwise fail for every item.
        var found = rows.findConnected(
                workspaceId, supported.stream().map(ItemRef::itemId).toList());
        var byId = supported.stream().collect(Collectors.toMap(ItemRef::itemId, Function.identity()));
        var checked = new HashSet<Long>();
        for (var row : found) {
            if (!checked.add(row.item().getRootId())) continue;
            var ref = Objects.requireNonNull(byId.get(row.item().getId()));
            access.authorize(workspaceId, ScmItemAccess.connectionId(ref), row.repository(), row.provider());
        }
        Map<Long, Instant> result = new HashMap<>();
        for (var row : found) {
            var work = row.work();
            if (work != null && work.mergedAt() != null) result.put(row.item().getId(), work.mergedAt());
        }
        return Map.copyOf(result);
    }
}
