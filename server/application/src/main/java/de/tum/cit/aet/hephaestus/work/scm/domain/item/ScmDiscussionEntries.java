package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.mentoring.together.Entry;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.work.spi.DiscussionEntries;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import java.util.Objects;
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
        return Set.of(ScmItemEvents.ISSUE, ScmItemEvents.PULL_REQUEST, ScmItemEvents.PULL_REQUEST_REVIEW);
    }

    @Override
    public Set<Entry> present(ItemRef item, Set<Entry> requested) {
        if (requested.isEmpty()) return Set.of();
        var work = items.find(item.workspaceId(), item.itemId())
                .filter(found -> found.kind().equals(item.kind()) && Objects.equals(found.sourceId(), item.sourceId()))
                .flatMap(found -> found.kind().equals(ScmItemEvents.PULL_REQUEST_REVIEW)
                        ? items.findParent(found, ScmItemEvents.PULL_REQUEST)
                        : Optional.of(found))
                .map(ItemRef::sourceId)
                .orElse(null);
        return work == null ? Set.of() : stored.present(item.workspaceId(), work, requested);
    }
}
