package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.work.registry.ScanScopes;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;

/** Whether an admin may read the repository of reviewed work on its provider. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@NamedInterface(name = "review", propagate = false)
public class WorkReadAccess {
    private final ProductItemQuery items;
    private final ScanScopes scanScopes;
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
                    .filter(item -> item.kind().isRepositoryWork() && !scanScopes.contains(item.kind()))
                    .map(ItemRef::parentId)
                    .filter(Objects::nonNull)
                    .filter(id -> !found.containsKey(id))
                    .collect(Collectors.toSet());
            var next = items.findAll(workspaceId, parents);
            found.putAll(next);
            level = next.values().stream().toList();
        }
        var allowed = new HashSet<Long>();
        var byItem = new HashMap<Long, Long>();
        for (long id : itemIds) {
            var item = found.get(id);
            if (item == null) continue;
            if (!item.kind().isRepositoryWork()) {
                allowed.add(id);
                continue;
            }
            var seen = new HashSet<Long>();
            while (item != null && !scanScopes.contains(item.kind()) && seen.add(item.itemId()))
                item = found.get(item.parentId());
            if (item != null && scanScopes.contains(item.kind()) && item.sourceId() != null)
                byItem.put(id, item.sourceId());
        }
        if (!byItem.isEmpty()) {
            var confirmed =
                    repositories.confirmedForAll(workspaceId, Set.copyOf(byItem.values()), () -> List.of(accountId));
            byItem.forEach((id, repo) -> {
                if (confirmed.contains(repo)) allowed.add(id);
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
        if (item == null || !item.kind().isRepositoryWork()) return false;
        while (!scanScopes.contains(item.kind())) {
            var parent = item.parentId();
            item = parent == null
                    ? null
                    : items.findAlsoRemoved(workspaceId, parent).orElse(null);
            if (item == null) return false;
        }
        var repository = item.sourceId();
        return repository != null
                && !repositories
                        .confirmedForAll(workspaceId, Set.of(repository), () -> List.of(accountId))
                        .isEmpty();
    }
}
