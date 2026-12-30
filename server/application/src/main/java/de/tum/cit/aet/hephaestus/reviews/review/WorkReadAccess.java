package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.work.registry.ScanScopes;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Source;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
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
        return readable(workspaceId, itemIds, accountId, true);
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
        Map<Source, Set<Feature>> grants = null;
        for (long id : itemIds) {
            var item = found.get(id);
            if (item == null) continue;
            if (!item.kind().isRepositoryWork()) {
                allowed.add(id);
                continue;
            }
            var work = item;
            var seen = new HashSet<Long>();
            while (item != null && !scanScopes.contains(item.kind()) && seen.add(item.itemId())) {
                item = found.get(item.parentId());
                if (item != null && !Objects.equals(work.connectionId(), item.connectionId())) break;
            }
            if (item == null || !scanScopes.contains(item.kind())) continue;
            if (grants == null) grants = repositories.features(workspaceId, accountId);
            if (permits(work, item, grants, includesEvidence)) allowed.add(id);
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
        var work = item;
        var seen = new HashSet<Long>();
        while (!scanScopes.contains(item.kind())) {
            if (!seen.add(item.itemId())) return false;
            var parent = item.parentId();
            item = parent == null
                    ? null
                    : items.findAlsoRemoved(workspaceId, parent).orElse(null);
            if (item == null || !Objects.equals(work.connectionId(), item.connectionId())) return false;
        }
        return permits(work, item, repositories.features(workspaceId, accountId), true);
    }

    private static boolean permits(
            ItemRef work, ItemRef root, Map<Source, Set<Feature>> grants, boolean includesEvidence) {
        var connection = work.connectionId();
        var repository = root.sourceId();
        return connection != null
                && connection.equals(root.connectionId())
                && repository != null
                && covers(
                        work.kind(),
                        grants.getOrDefault(new Source(connection, repository), Set.of()),
                        includesEvidence);
    }

    /** A result names the reviewed item but can also quote linked issues. Only saved cases record those links. */
    static boolean covers(ItemKind kind, Set<Feature> granted, boolean includesIssues) {
        return switch (kind.value()) {
            case "scm.issue" -> granted.contains(Feature.ISSUES);
            case "scm.pull_request", "scm.pull_request_review" ->
                granted.contains(Feature.CHANGES)
                        && granted.contains(Feature.FILES)
                        && (!includesIssues || granted.contains(Feature.ISSUES));
            case "scm.file", "scm.repository" -> granted.contains(Feature.FILES);
            default -> false;
        };
    }
}
