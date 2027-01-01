package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item;

import de.tum.cit.aet.hephaestus.context.access.scm.ScmItemAccess;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.DiscussionEntries;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Review items read the discussion of their parent pull request. A new comment changes no older entry. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ScmDiscussionEntries implements DiscussionEntries {
    private final StoredWorkReader stored;
    private final ScmItemAccess items;

    @Override
    public Set<ItemKind> kinds() {
        return Set.of(
                ScmItemEvents.ISSUE,
                ScmItemEvents.PULL_REQUEST,
                ScmItemEvents.PULL_REQUEST_REVIEW,
                ScmItemEvents.WORK_ITEM,
                ScmItemEvents.MERGE_REQUEST);
    }

    @Override
    public Set<Entry> present(ItemRef item, Set<Entry> requested) {
        if (requested.isEmpty()) return Set.of();
        var work = items.find(item.workspaceId(), item.itemId())
                .filter(item::equals)
                .flatMap(found -> found.kind().equals(ScmItemEvents.PULL_REQUEST_REVIEW)
                        ? items.findParent(found, ScmItemEvents.PULL_REQUEST)
                        : Optional.of(found))
                .flatMap(items::selectedRow)
                .orElse(null);
        return work == null ? Set.of() : stored.present(item.workspaceId(), work, requested);
    }
}
