package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Source;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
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
    private final ItemDescriptorRegistry descriptors;

    /** The review whose evidence a reader opens, or no review where only the work is named. */
    public record Reviewed(@Nullable UUID reviewId, long itemId) {
        public static Reviewed of(Review review) {
            return new Reviewed(review.getId(), review.getItemId());
        }
    }

    /** Check the work again when an external client opens a finding, including each source of feedback. */
    public void requireReadable(long workspaceId, Set<Reviewed> requested, long accountId) {
        if (requested.isEmpty() || !readable(workspaceId, requested, accountId).containsAll(requested))
            throw new EntityNotFoundException("Review work", "unavailable");
    }

    /** Resolve each level in one read. Missing work and broken parent chains cannot prove repository access. */
    public Set<Reviewed> readable(long workspaceId, Set<Reviewed> requested, long accountId) {
        var items = requested.stream().map(Reviewed::itemId).collect(Collectors.toSet());
        var allowed = readable(workspaceId, items, accountId, true);
        return requested.stream()
                .filter(review -> allowed.contains(review.itemId()))
                .collect(Collectors.toSet());
    }

    /** The attempt list names the item and its status without quoting a review's evidence. */
    public Set<Long> readableAttempts(long workspaceId, Set<Long> itemIds, long accountId) {
        return readable(workspaceId, itemIds, accountId, false);
    }

    private Set<Long> readable(long workspaceId, Set<Long> itemIds, long accountId, boolean includesEvidence) {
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
        Map<Source, Set<Feature>> grants = null;
        for (long id : itemIds) {
            var item = found.get(id);
            if (item == null) continue;
            if (!item.kind().isRepositoryWork()) {
                allowed.add(id);
                continue;
            }
            var owner = repository(item, found::get);
            if (owner == null) continue;
            if (grants == null) grants = repositories.features(workspaceId, accountId);
            if (permits(item, owner, grants, includesEvidence)) allowed.add(id);
        }
        return allowed;
    }

    /** A trial quotes the work it read. A saved trial stays on the routes of its case. */
    public boolean permitsInHistory(Review review, long accountId) {
        if (review.isSavedTrial()) return false;
        return !review.isTrialOfAnother(accountId) || permits(review.getWorkspaceId(), Reviewed.of(review), accountId);
    }

    /** Work that no repository holds, such as a board, has no reader list that could confirm the account. */
    public boolean permits(long workspaceId, Reviewed request, long accountId) {
        var item = items.findAlsoRemoved(workspaceId, request.itemId()).orElse(null);
        if (item == null) return false;
        var owner =
                repository(item, id -> items.findAlsoRemoved(workspaceId, id).orElse(null));
        return owner != null && permits(item, owner, repositories.features(workspaceId, accountId), true);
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

    /**
     * A result names the reviewed item but can also quote linked issues, so a reader of it needs the issues too.
     */
    private boolean permits(ItemRef work, ItemRef owner, Map<Source, Set<Feature>> grants, boolean includesEvidence) {
        var connection = owner.connectionId();
        var repository = owner.sourceId();
        var descriptor = descriptors.descriptorFor(work.kind()).orElse(null);
        if (connection == null || descriptor == null) return false;
        var required = descriptor.repositoryFeatures();
        var granted = grants.getOrDefault(new Source(connection, repository), Set.of());
        return !required.isEmpty()
                && granted.containsAll(required)
                && (!includesEvidence
                        || granted.contains(Feature.ISSUES)
                        || descriptor.evidence().linkedIssueSources().isEmpty());
    }
}
