package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCaptureState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceContentState;
import de.tum.cit.aet.hephaestus.work.evidence.capture.JobFolderIndex;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.registry.ScanScopes;
import de.tum.cit.aet.hephaestus.work.spi.ItemDescriptor;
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
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/** Whether an admin may read the repository of reviewed work on its provider. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@NamedInterface(name = "review", propagate = false)
public class WorkReadAccess {
    private final ProductItemQuery items;
    private final ScanScopes scanScopes;
    private final RepositoryReadAccess repositories;

    private final ItemDescriptorRegistry descriptors;
    private final ReviewJobRepository jobs;
    private final ObjectMapper mapper;

    /** A missing review ID gives no proof of which sources a result used. */
    @NamedInterface(name = "review", propagate = false)
    public record Reviewed(@Nullable UUID reviewId, long itemId) {}

    /** Check the work again when an external client opens a finding, including each source of feedback. */
    public void requireReadable(long workspaceId, Set<Reviewed> requested, long accountId) {
        if (requested.isEmpty() || !readable(workspaceId, requested, accountId).containsAll(requested))
            throw new EntityNotFoundException("Review work", "unavailable");
    }

    public Set<Reviewed> readable(long workspaceId, Set<Reviewed> requested, long accountId) {
        return readable(workspaceId, requested, accountId, true);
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
        var allowed = new HashSet<Reviewed>();
        var pending = new HashMap<Reviewed, ItemKind>();
        Map<Source, Set<Feature>> grants = null;
        for (var request : requested) {
            long id = request.itemId();
            var item = found.get(id);
            if (item == null) continue;
            if (!item.kind().isRepositoryWork()) {
                allowed.add(request);
                continue;
            }
            var work = item;
            var seen = new HashSet<Long>();
            while (item != null && !scanScopes.contains(item.kind()) && seen.add(item.itemId())) {
                item = found.get(item.parentId());
                if (item != null && !Objects.equals(work.sourceTool(), item.sourceTool())) break;
            }
            if (item == null || !scanScopes.contains(item.kind())) continue;
            if (grants == null) grants = repositories.features(workspaceId, accountId);
            check(request, work, item, grants, includesEvidence, allowed, pending);
        }
        allowWithoutIssues(workspaceId, pending, allowed);
        return allowed;
    }

    /** A trial quotes the work it read. A saved trial stays on the routes of its case. */
    public boolean permitsInHistory(Review review, long accountId) {
        if (review.isSavedTrial()) return false;
        return !review.isTrialOfAnother(accountId)
                || permits(review.getWorkspaceId(), new Reviewed(review.getId(), review.getItemId()), accountId);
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
        if (item == null || !item.kind().isRepositoryWork()) return false;
        var work = item;
        var seen = new HashSet<Long>();
        while (!scanScopes.contains(item.kind())) {
            if (!seen.add(item.itemId())) return false;
            var parent = item.parentId();
            item = parent == null
                    ? null
                    : items.findAlsoRemoved(workspaceId, parent).orElse(null);
            if (item == null || !Objects.equals(work.sourceTool(), item.sourceTool())) return false;
        }
        var allowed = new HashSet<Reviewed>();
        var pending = new HashMap<Reviewed, ItemKind>();
        check(request, work, item, repositories.features(workspaceId, accountId), true, allowed, pending);
        allowWithoutIssues(workspaceId, pending, allowed);
        return allowed.contains(request);
    }

    private void check(
            Reviewed request,
            ItemRef work,
            ItemRef root,
            Map<Source, Set<Feature>> grants,
            boolean includesEvidence,
            Set<Reviewed> allowed,
            Map<Reviewed, ItemKind> pending) {
        var repository = root.sourceId();
        if (work.sourceTool() == null || !work.sourceTool().equals(root.sourceTool()) || repository == null) return;
        var descriptor = descriptors.descriptorFor(work.kind()).orElse(null);
        if (!(descriptor instanceof ItemDescriptor.RepositoryWork repositoryWork)) return;
        var required = repositoryWork.repositoryFeatures();
        if (required.isEmpty() || !RepositoryReadAccess.permits(grants, repository, required)) return;
        if (includesEvidence
                && !descriptor.evidence().linkedIssueSources().isEmpty()
                && !RepositoryReadAccess.permits(grants, repository, withIssues(required))) {
            if (request.reviewId() != null) pending.put(request, work.kind());
        } else {
            allowed.add(request);
        }
    }

    private static Set<Feature> withIssues(Set<Feature> required) {
        var all = new HashSet<>(required);
        all.add(Feature.ISSUES);
        return all;
    }

    private void allowWithoutIssues(long workspaceId, Map<Reviewed, ItemKind> pending, Set<Reviewed> allowed) {
        if (pending.isEmpty()) return;
        var ids = pending.keySet().stream()
                .map(Reviewed::reviewId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        var empty = new HashMap<Reviewed, Boolean>();
        for (var row : jobs.findReviewSources(workspaceId, ids)) {
            var key = new Reviewed(row.getReviewId(), row.getItemId());
            var kind = pending.get(key);
            if (kind != null) empty.merge(key, withoutIssues(kind, row.getSummary()), Boolean::logicalAnd);
        }
        empty.forEach((key, proven) -> {
            if (proven) allowed.add(key);
        });
    }

    /** The retained inventory lists every contribution, including the record that every practice reads. */
    private boolean withoutIssues(ItemKind kind, @Nullable String summary) {
        if (summary == null) return false;
        try {
            var inventory = mapper.readValue(summary, JobFolderIndex.Retained.class);
            if (inventory == null || !kind.value().equals(inventory.itemKind())) return false;
            var evidence = descriptors.require(kind).evidence();
            boolean record = false;
            for (var source : inventory.sources()) {
                if (evidence.recordSource().equals(source.kind())
                        && source.state() instanceof SourceCaptureState.Available) record = true;
                if (evidence.linkedIssueSources().contains(source.kind())
                        && !(source.state() instanceof SourceCaptureState.NotCollected)
                        && !(source.state() instanceof SourceCaptureState.Available available
                                && available.content() == SourceContentState.EMPTY)) return false;
            }
            return record;
        } catch (JacksonException invalid) {
            return false;
        }
    }
}
