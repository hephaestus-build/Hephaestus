package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.function.LongFunction;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;

/** Whether an admin may read the repository of reviewed work on its provider. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@NamedInterface(name = "review", propagate = false)
public class WorkReadAccess {
    private final ProductItemQuery items;
    private final RepositoryReadAccess repositories;

    /** Check the work again when an external client opens a finding, including each source of feedback. */
    public void requireReadable(long workspaceId, Set<Long> itemIds, long accountId) {
        if (itemIds.isEmpty() || !readable(workspaceId, itemIds, accountId).containsAll(itemIds))
            throw new EntityNotFoundException("Review work", "unavailable");
    }

    /** Resolve each level in one read. Missing work and broken parent chains cannot prove repository access. */
    public Set<Long> readable(long workspaceId, Set<Long> itemIds, long accountId) {
        var found = new HashMap<>(items.findAll(workspaceId, itemIds));
        var level = found.values().stream().toList();
        while (!level.isEmpty()) {
            var parents = level.stream()
                    .filter(item ->
                            item.kind().isRepositoryWork() && !item.kind().isRepository())
                    .map(ItemRef::parentId)
                    .filter(Objects::nonNull)
                    .filter(id -> !found.containsKey(id))
                    .collect(Collectors.toSet());
            var next = items.findAll(workspaceId, parents);
            found.putAll(next);
            level = next.values().stream().toList();
        }
        var allowed = new HashSet<Long>();
        var byItem = new HashMap<Long, ItemRef>();
        for (long id : itemIds) {
            var item = found.get(id);
            if (item == null) continue;
            if (!item.kind().isRepositoryWork()) {
                allowed.add(id);
                continue;
            }
            var owner = repository(item, found::get);
            if (owner != null) byItem.put(id, owner);
        }
        if (!byItem.isEmpty()) {
            var confirmed = repositories.confirmedByConnection(workspaceId, accountId);
            byItem.forEach((id, owner) -> {
                var connection = owner.connectionId();
                var source = owner.sourceId();
                if (connection != null
                        && source != null
                        && confirmed.getOrDefault(connection, Set.of()).contains(source)) allowed.add(id);
            });
        }
        return allowed;
    }

    /** A trial quotes the work it read. A saved trial stays on the routes of its case. */
    public boolean permitsInHistory(Review review, long accountId) {
        if (review.isSavedTrial()) return false;
        return !review.isTrialOfAnother(accountId) || permits(review.getWorkspaceId(), review.getItemId(), accountId);
    }

    /** Work that no repository holds, such as a board, has no reader list that could confirm the account. */
    public boolean permits(long workspaceId, long itemId, long accountId) {
        var item = items.findAlsoRemoved(workspaceId, itemId).orElse(null);
        if (item == null) return false;
        var owner =
                repository(item, id -> items.findAlsoRemoved(workspaceId, id).orElse(null));
        if (owner == null) return false;
        var connection = owner.connectionId();
        var source = owner.sourceId();
        return connection != null
                && source != null
                && repositories
                        .proof(workspaceId, connection, source, accountId)
                        .isPresent();
    }

    private static @Nullable ItemRef repository(ItemRef first, LongFunction<@Nullable ItemRef> lookup) {
        var seen = new HashSet<Long>();
        var item = first;
        while (item != null && item.kind().isRepositoryWork() && seen.add(item.itemId())) {
            if (item.workspaceId() != first.workspaceId()
                    || !Objects.equals(item.connectionId(), first.connectionId())
                    || !Objects.equals(item.sourceTool(), first.sourceTool())) return null;
            if (item.kind().isRepository()) return item;
            var parent = item.parentId();
            if (parent == null) return null;
            item = lookup.apply(parent);
        }
        return null;
    }
}
