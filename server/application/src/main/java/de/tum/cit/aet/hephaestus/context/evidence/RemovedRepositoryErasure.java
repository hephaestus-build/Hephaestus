package de.tum.cit.aet.hephaestus.context.evidence;

import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.mapping;
import static java.util.stream.Collectors.toList;

import de.tum.cit.aet.hephaestus.context.entities.items.item.ItemRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemQueryRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemQueryRepository.HeldItem;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemErasure;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemErasure.Reason;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RemovedRepositoryWork;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class RemovedRepositoryErasure implements RemovedRepositoryWork {
    private final ScmItemQueryRepository work;
    private final ItemRepository items;
    private final List<ItemErasure> modules;
    private final ConversationCopies conversations;

    @Override
    public Optional<Instant> erase(long workspaceId, long connectionId, Collection<Long> repositoryIds) {
        var gone = eraseDerived(workspaceId, connectionId, repositoryIds);
        if (gone.isEmpty()) return Optional.empty();
        return Optional.of(conversations.forgetItems(workspaceId, gone, firstStored(workspaceId, gone)));
    }

    @Override
    public void eraseAgain(long workspaceId, long connectionId, Collection<Long> repositoryIds, Instant through) {
        var gone = eraseDerived(workspaceId, connectionId, repositoryIds);
        if (!gone.isEmpty()) conversations.forgetItems(workspaceId, gone, firstStored(workspaceId, gone), through);
    }

    private Set<Long> eraseDerived(long workspaceId, long connectionId, Collection<Long> repositoryIds) {
        var held = work.onlyOf(workspaceId, connectionId, repositoryIds.toArray(Long[]::new));
        var kinds =
                held.stream().collect(groupingBy(HeldItem::kind, TreeMap::new, mapping(HeldItem::itemId, toList())));
        for (var module : modules)
            kinds.forEach((kind, ids) -> module.erase(workspaceId, new ItemKind(kind), ids, Reason.REMOVED_HERE));
        return held.stream().map(HeldItem::itemId).collect(Collectors.toUnmodifiableSet());
    }

    private Instant firstStored(long workspaceId, Set<Long> gone) {
        return items.firstStored(workspaceId, gone.toArray(Long[]::new));
    }
}
