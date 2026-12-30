package de.tum.cit.aet.hephaestus.work.scm.workspace.adapter;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.contract.ItemReaders;
import de.tum.cit.aet.hephaestus.work.contract.WorkItems;
import de.tum.cit.aet.hephaestus.work.contract.WorkItems.Stored;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemSourceAccess;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository.MonitorCandidate;
import de.tum.cit.aet.hephaestus.work.scm.workspace.settings.WorkspaceTeamRepositorySettingsRepository;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ItemReadersAdapter implements ItemReaders {
    private static final Set<String> PLACES = Set.of(ScmItemEvents.ISSUE.value(), ScmItemEvents.PULL_REQUEST.value());

    private final WorkItems work;
    private final RepositoryReadAccess access;
    private final RepositoryRepository repositories;
    private final IdentityProviderLookup providers;
    private final ScmItemSourceAccess sources;
    private final WorkspaceTeamRepositorySettingsRepository settings;

    /** An item with the id of its repository, which is not the id of the repository's own item. */
    private record Located(Stored item, long repositoryId) {}

    @Override
    @Transactional(readOnly = true)
    public Set<Long> readableByEveryReaderOf(long workspaceId, long placeItemId, Collection<Long> itemIds) {
        var wanted = new HashSet<>(itemIds);
        wanted.add(placeItemId);
        var located = locate(workspaceId, wanted);
        var place = located.get(placeItemId);
        if (place == null || !PLACES.contains(place.item().kind())) return Set.of();

        var candidates = itemIds.stream()
                .distinct()
                .map(located::get)
                .filter(Objects::nonNull)
                .filter(found ->
                        sources.permits(ref(workspaceId, found.item()), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .toList();
        var onGitHub = onGitHub(candidates.stream().map(Located::repositoryId).collect(Collectors.toSet()));
        // Without an account, only a public repository is confirmed.
        Set<Long> open = onGitHub.isEmpty() ? Set.of() : access.confirmedForAll(workspaceId, onGitHub, List::of);
        return candidates.stream()
                .filter(found -> found.repositoryId() == place.repositoryId()
                        // A GitHub repository has one set of readers. A GitLab project can limit issues, merge requests
                        // and files each to fewer people, and nothing stored says whether it does.
                        ? onGitHub.contains(found.repositoryId())
                                || found.item().kind().equals(place.item().kind())
                        : open.contains(found.repositoryId()))
                .map(found -> found.item().id())
                .collect(Collectors.toUnmodifiableSet());
    }

    @Override
    @Transactional(readOnly = true)
    public Set<Long> hiddenFromContributions(long workspaceId, Collection<Long> itemIds) {
        var hidden = settings.findHiddenRepositoryIdsByWorkspace(workspaceId);
        if (hidden.isEmpty()) return Set.of();
        return locate(workspaceId, Set.copyOf(itemIds)).values().stream()
                .filter(found -> hidden.contains(found.repositoryId()))
                .map(found -> found.item().id())
                .collect(Collectors.toUnmodifiableSet());
    }

    private Map<Long, Located> locate(long workspaceId, Set<Long> ids) {
        var items = present(workspaceId, ids);
        var repositoryItems = new HashMap<Long, Long>();
        for (long id : items.keySet()) {
            Long repository = work.repositoryItemId(workspaceId, id);
            if (repository != null) repositoryItems.put(id, repository);
        }
        var parents = present(workspaceId, Set.copyOf(repositoryItems.values()));
        var located = new HashMap<Long, Located>();
        repositoryItems.forEach((id, repository) -> {
            var parent = parents.get(repository);
            if (parent != null && parent.sourceId() != null)
                located.put(id, new Located(Objects.requireNonNull(items.get(id)), parent.sourceId()));
        });
        return located;
    }

    private Set<Long> onGitHub(Set<Long> repositoryIds) {
        if (repositoryIds.isEmpty()) return Set.of();
        var found = repositories.findMonitorCandidates(List.copyOf(repositoryIds));
        var known = providers.requireByIds(
                found.stream().map(MonitorCandidate::providerId).collect(Collectors.toSet()));
        return found.stream()
                .filter(repository -> Objects.requireNonNull(known.get(repository.providerId()))
                                .type()
                        == IdentityProviderType.GITHUB)
                .map(MonitorCandidate::id)
                .collect(Collectors.toSet());
    }

    private Map<Long, Stored> present(long workspaceId, Set<Long> ids) {
        if (ids.isEmpty()) return Map.of();
        return work.items(workspaceId, ids).stream()
                .filter(item -> item.removedAt() == null)
                .collect(Collectors.toMap(Stored::id, Function.identity()));
    }

    private static ItemRef ref(long workspaceId, Stored item) {
        return new ItemRef(
                workspaceId,
                item.id(),
                new ItemKind(item.kind()),
                item.sourceId(),
                item.parentId(),
                item.connectionId(),
                item.sourceTool());
    }
}
