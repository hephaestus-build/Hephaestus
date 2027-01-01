package de.tum.cit.aet.hephaestus.work.scm.workspace.adapter;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.contract.ItemReaders;
import de.tum.cit.aet.hephaestus.work.contract.WorkItems;
import de.tum.cit.aet.hephaestus.work.contract.WorkItems.Stored;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.item.ItemRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemSourceAccess;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredWorkReader;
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
    private final WorkItems work;
    private final ItemRepository repository;
    private final RepositoryReadAccess access;
    private final StoredWorkReader stored;
    private final IdentityProviderLookup providers;
    private final ScmItemSourceAccess sources;

    /** An item with the id of its repository, which is not the id of the repository's own item. */
    private record Located(Stored item, long repositoryId) {}

    @Override
    @Transactional(readOnly = true)
    public Set<Long> readableByEveryReaderOf(long workspaceId, long placeItemId, Collection<Long> itemIds) {
        var wanted = new HashSet<>(itemIds);
        wanted.add(placeItemId);
        var located = locate(workspaceId, wanted);
        var place = located.get(placeItemId);
        if (place == null) return Set.of();
        var kind = new ItemKind(place.item().kind());
        if (!kind.isChange() && !kind.isIssue()) return Set.of();

        var candidates = itemIds.stream()
                .distinct()
                .map(located::get)
                .filter(Objects::nonNull)
                .filter(found ->
                        sources.permits(ref(workspaceId, found.item()), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .toList();
        var undivided = undivided(candidates.stream().map(Located::repositoryId).collect(Collectors.toSet()));
        // Without an account, only a public repository is confirmed.
        Set<Long> open = undivided.isEmpty() ? Set.of() : access.confirmedForAll(workspaceId, undivided, List::of);
        return candidates.stream()
                .filter(found -> found.repositoryId() == place.repositoryId()
                        // Elsewhere the repository can limit each kind of work to fewer people, and nothing stored says
                        // whether it does.
                        ? undivided.contains(found.repositoryId())
                                || found.item().kind().equals(place.item().kind())
                        : open.contains(found.repositoryId()))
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
        if (repositoryItems.isEmpty()) return Map.of();
        var parents = repository.findByWorkspaceIdAndIdIn(workspaceId,
                repositoryItems.values().stream().distinct().toList());
        var located = new HashMap<Long, Located>();
        for (var parent : parents) {
            var server = parent.getServerId();
            var nativeId = parent.getNativeId();
            if (server == null || parent.getRemovedAt() != null || !parent.getKind().isRepository()
                    || nativeId == null || !nativeId.matches("[1-9][0-9]{0,17}")) continue;
            var storedId = stored.repositoryId(server, Long.parseLong(nativeId));
            if (storedId.isEmpty()) continue;
            for (var item : items.values()) {
                if (parent.getId().equals(repositoryItems.get(item.id()))
                        && Objects.equals(new ItemKind(item.kind()).sourceTool(), parent.getSourceTool())
                        && item.connectionId() != null)
                    located.put(item.id(), new Located(item, storedId.get()));
            }
        }
        return located;
    }

    /** The repositories that show all their work to each reader. */
    private Set<Long> undivided(Set<Long> repositoryIds) {
        if (repositoryIds.isEmpty()) return Set.of();
        var found = stored.repositories(repositoryIds);
        var known = providers.requireByIds(
                found.stream().map(StoredRepository::providerId).collect(Collectors.toSet()));
        return found.stream()
                .filter(repository -> Objects.requireNonNull(known.get(repository.providerId()))
                        .type()
                        .showsAllWorkToEachReader())
                .map(StoredRepository::id)
                .collect(Collectors.toSet());
    }

    private Map<Long, Stored> present(long workspaceId, Set<Long> ids) {
        if (ids.isEmpty()) return Map.of();
        return work.items(workspaceId, ids).stream()
                .filter(item -> item.removedAt() == null)
                .collect(Collectors.toMap(Stored::id, Function.identity()));
    }

    private static ItemRef ref(long workspaceId, Stored item) {
        return new ItemRef(workspaceId, item.id(), new ItemKind(item.kind()), item.connectionId());
    }
}
