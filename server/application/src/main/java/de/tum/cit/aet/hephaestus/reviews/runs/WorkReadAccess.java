package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.context.entities.items.contract.WorkItems;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.MonitoredRepositoryQuery;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReadAccess.Source;
import de.tum.cit.aet.hephaestus.context.evidence.CopiedItems;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.contract.ReadableWork;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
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
public class WorkReadAccess implements ReadableWork {
    private final ProductItemQuery items;
    private final RepositoryReadAccess repositories;
    private final ItemDescriptorRegistry descriptors;
    private final ReviewRepository reviews;
    private final WorkItems rows;
    private final CopiedItems copied;
    private final MonitoredRepositoryQuery monitored;

    /** The review whose evidence a reader opens, or no review where only the work is named. */
    @NamedInterface(name = "review", propagate = false)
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
        return readable(workspaceId, requested, accountId, true);
    }

    @Override
    public Set<Long> readableBy(long workspaceId, long accountId, Set<Long> itemIds) {
        return readableAttempts(workspaceId, itemIds, accountId);
    }

    /** The attempt list names the item and its status without quoting a review's evidence. */
    public Set<Long> readableAttempts(long workspaceId, Set<Long> itemIds, long accountId) {
        var requested = itemIds.stream().map(id -> new Reviewed(null, id)).collect(Collectors.toSet());
        return readable(workspaceId, requested, accountId, false).stream()
                .map(Reviewed::itemId)
                .collect(Collectors.toSet());
    }

    private Set<Reviewed> readable(
            long workspaceId, Set<Reviewed> requested, long accountId, boolean includesEvidence) {
        var itemIds = requested.stream().map(Reviewed::itemId).collect(Collectors.toSet());
        var parentIds = new HashMap<Long, Long>();
        var found = new HashMap<>(items.findAll(workspaceId, itemIds, parentIds));
        var level = found.values().stream().toList();
        while (!level.isEmpty()) {
            var parents = level.stream()
                    .filter(item ->
                            item.kind().isRepositoryWork() && !item.kind().isRepository())
                    .map(item -> parentIds.get(item.itemId()))
                    .filter(Objects::nonNull)
                    .filter(id -> !found.containsKey(id))
                    .collect(Collectors.toSet());
            var next = items.findAll(workspaceId, parents, parentIds);
            found.putAll(next);
            level = next.values().stream().toList();
        }
        var roots = found.values().stream()
                .filter(item -> item.kind().isRepository())
                .map(ItemRef::itemId)
                .toList();
        var repositoryIds = monitored.repositoryIds(workspaceId, roots);
        var allowed = new HashSet<Reviewed>();
        var unproven = new HashSet<Reviewed>();
        Map<Source, Set<Feature>> grants = null;
        for (var request : requested) {
            var item = found.get(request.itemId());
            if (item == null) continue;
            if (!item.kind().isRepositoryWork()) {
                allowed.add(request);
                continue;
            }
            var owner = repository(item, found::get, parentIds);
            if (owner == null) continue;
            if (grants == null) grants = repositories.features(workspaceId, accountId);
            switch (decide(item, owner, repositoryIds, grants, includesEvidence)) {
                case ALLOWED -> allowed.add(request);
                case ONLY_WITHOUT_ISSUES -> unproven.add(request);
                case REFUSED -> {}
            }
        }
        allowed.addAll(withoutIssues(workspaceId, unproven));
        return allowed;
    }

    /** A trial quotes the work it read. A saved trial stays on the routes of its case. */
    public boolean permitsInHistory(Review review, long accountId) {
        if (review.isSavedTrial()) return false;
        return !review.isTrialOfAnother(accountId) || permits(review.getWorkspaceId(), Reviewed.of(review), accountId);
    }

    /**
     * Whether a trial may quote its work to the account, also to the one who started it. The words of repository work
     * can come from linked issues. {@code OpenWork} decides about all other work.
     */
    public boolean permitsTrialQuotes(Review review, long accountId) {
        var item = items.findAlsoRemoved(review.getWorkspaceId(), review.getItemId())
                .orElse(null);
        return item != null
                && (!item.kind().isRepositoryWork()
                        || permits(
                                review.getWorkspaceId(), new Reviewed(review.getId(), review.getItemId()), accountId));
    }

    /** Work that no repository holds, such as a board, has no reader list that could confirm the account. */
    public boolean permits(long workspaceId, Reviewed request, long accountId) {
        var item = items.findAlsoRemoved(workspaceId, request.itemId()).orElse(null);
        if (item == null) return false;
        var repositoryId = rows.repositoryItemId(workspaceId, item.itemId());
        var owner = repositoryId == null
                ? null
                : items.find(workspaceId, repositoryId).orElse(null);
        if (owner == null) return false;
        var repositoryIds = monitored.repositoryIds(workspaceId, List.of(owner.itemId()));
        return switch (decide(item, owner, repositoryIds, repositories.features(workspaceId, accountId), true)) {
            case ALLOWED -> true;
            case ONLY_WITHOUT_ISSUES ->
                withoutIssues(workspaceId, Set.of(request)).contains(request);
            case REFUSED -> false;
        };
    }

    private static @Nullable ItemRef repository(
            ItemRef first, LongFunction<@Nullable ItemRef> lookup, Map<Long, Long> parentIds) {
        var seen = new HashSet<Long>();
        var item = first;
        while (item != null && item.kind().isRepositoryWork() && seen.add(item.itemId())) {
            if (item.workspaceId() != first.workspaceId()
                    || !Objects.equals(item.sourceTool(), first.sourceTool())
                    || !Objects.equals(item.connectionId(), first.connectionId())) return null;
            if (item.kind().isRepository()) return item;
            var parent = parentIds.get(item.itemId());
            if (parent == null) return null;
            item = lookup.apply(parent);
        }
        return null;
    }

    private enum Decision {
        ALLOWED,
        ONLY_WITHOUT_ISSUES,
        REFUSED
    }

    /** A result names the reviewed item but can also quote linked issues, so a reader of it can need the issues too. */
    private Decision decide(
            ItemRef work,
            ItemRef owner,
            Map<ItemRef, Long> repositoryIds,
            Map<Source, Set<Feature>> grants,
            boolean includesEvidence) {
        var repository = repositoryIds.get(owner);
        if (repository == null || !Objects.equals(work.sourceTool(), owner.sourceTool())) return Decision.REFUSED;
        var descriptor = descriptors.descriptorFor(work.kind()).orElse(null);
        if (work.connectionId() == null
                || !work.connectionId().equals(owner.connectionId())
                || !(descriptor instanceof ItemDescriptor.RepositoryWork repositoryWork)) {
            return Decision.REFUSED;
        }
        var required = repositoryWork.repositoryFeatures();
        if (required.isEmpty() || !RepositoryReadAccess.permits(grants, repository, required)) return Decision.REFUSED;
        return !includesEvidence
                        || descriptor.evidence().linkedIssueSources().isEmpty()
                        || RepositoryReadAccess.permits(grants, repository, withIssues(required))
                ? Decision.ALLOWED
                : Decision.ONLY_WITHOUT_ISSUES;
    }

    private static Set<Feature> withIssues(Set<Feature> required) {
        var all = EnumSet.of(Feature.ISSUES);
        all.addAll(required);
        return all;
    }

    /**
     * The reviews that read no issue: neither their copy of the work nor a copy that an earlier review of it read was
     * made from one. No review or no copy proves nothing.
     */
    private Set<Reviewed> withoutIssues(long workspaceId, Set<Reviewed> requested) {
        var ids = requested.stream()
                .map(Reviewed::reviewId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        if (ids.isEmpty()) return Set.of();
        var read = reviews.readCopies(workspaceId, ids);
        var copies = read.stream()
                .map(ReviewRepository.ReadCopy::getCopyId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        if (copies.isEmpty()) return Set.of();
        var kinds = descriptors.all().stream()
                .filter(descriptor -> descriptor instanceof ItemDescriptor.RepositoryWork work
                        && work.repositoryFeatures().contains(Feature.ISSUES))
                .map(descriptor -> descriptor.kind().value())
                .collect(Collectors.toSet());
        var proven = copied.without(workspaceId, copies, rows.idsOfKinds(workspaceId, kinds));
        var found = new HashMap<Reviewed, Boolean>();
        for (var row : read) {
            var copy = row.getCopyId();
            found.merge(
                    new Reviewed(row.getReviewId(), row.getItemId()),
                    copy != null && proven.contains(copy),
                    Boolean::logicalAnd);
        }
        return requested.stream()
                .filter(request -> found.getOrDefault(request, false))
                .collect(Collectors.toSet());
    }
}
