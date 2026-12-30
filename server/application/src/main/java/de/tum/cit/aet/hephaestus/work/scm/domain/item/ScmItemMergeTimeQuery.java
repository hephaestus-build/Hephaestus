package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemMergeTimeQuery;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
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
    private final ScmItemQueryRepository queries;
    private final RepositoryRepository repositories;
    private final ScmRepositoryAccess access;

    @Override
    @Transactional(readOnly = true)
    public Map<Long, Instant> mergedAt(long workspaceId, List<ItemRef> refs) {
        if (workspaceId <= 0 || refs.stream().anyMatch(ref -> ref.workspaceId() != workspaceId))
            throw new ItemCaptureException(
                    ItemCaptureCode.ITEM_NOT_VISIBLE, "Item does not belong to the requested workspace");
        var supported = refs.stream()
                .filter(ref -> ref.kind().equals(ScmItemEvents.PULL_REQUEST)
                        || ref.kind().equals(ScmItemEvents.PULL_REQUEST_REVIEW))
                .distinct()
                .toList();
        if (supported.isEmpty()) return Map.of();
        items.requireAll(workspaceId, supported);
        var rows = queries.mergeFacts(
                workspaceId,
                supported.stream().map(ItemRef::itemId).toList(),
                ScmItemEvents.REPOSITORY.value(),
                ScmItemEvents.PULL_REQUEST_REVIEW.value(),
                ScmItemEvents.PULL_REQUEST.value());
        // An item whose merge facts are incomplete keeps an unknown merge time. A missing fact about one item is not
        // a fact about the others, and a reader such as the timing route would otherwise fail for every item.
        var complete = rows.stream()
                .filter(row -> row.getPullId() != null
                        && row.getRepositoryItemId() != null
                        && row.getRepositoryId() != null
                        && "PULL_REQUEST".equals(row.getIssueType()))
                .toList();
        var repositoryRows = repositories
                .findAllById(complete.stream()
                        .map(ScmItemQueryRepository.MergeRow::getRepositoryId)
                        .filter(Objects::nonNull)
                        .distinct()
                        .toList())
                .stream()
                .collect(Collectors.toMap(Repository::getId, Function.identity()));
        var providers = access.providersFor(repositoryRows.values());
        var byId = supported.stream().collect(Collectors.toMap(ItemRef::itemId, Function.identity()));
        var checked = new HashSet<Long>();
        for (var row : complete) {
            var repository = repositoryRows.get(row.getRepositoryId());
            if (repository == null || !checked.add(Objects.requireNonNull(row.getRepositoryItemId()))) continue;
            var ref = Objects.requireNonNull(byId.get(row.getId()));
            access.authorize(
                    workspaceId,
                    ScmItemAccess.connectionId(ref),
                    repository,
                    Objects.requireNonNull(providers.get(repository.getProviderId())));
        }
        Map<Long, Instant> result = new HashMap<>();
        for (var row : complete) {
            Instant at = row.getMergedAt();
            if (at != null && repositoryRows.containsKey(row.getRepositoryId())) result.put(row.getId(), at);
        }
        return Map.copyOf(result);
    }
}
