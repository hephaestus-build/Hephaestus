package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Registers mirrored work as members of an authorized repository item. Registration only indexes the work: it records
 * no event and pins no version, so half-synced work is indexed and no review occasion is invented.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ScmWorkItemIndex {
    private final ItemIndexService writer;
    private final ScmItemQueryRepository queries;
    private final StoredWorkReader stored;

    /** Indexes the repository's live issues and pull requests that have no active item in its workspace. */
    void reconcile(ItemRef repository) {
        register(repository, ScmItemEvents.PULL_REQUEST);
        register(repository, ScmItemEvents.ISSUE);
    }

    private void register(ItemRef repository, ItemKind kind) {
        var indexed = Set.copyOf(queries.sourcesBelow(repository.workspaceId(), repository.itemId(), kind.value()));
        for (long source : stored.live(Objects.requireNonNull(repository.sourceId()), kind)) {
            if (indexed.contains(source)) continue;
            var item = writer.upsert(new ItemRegistration(repository.workspaceId(), kind, source, repository.itemId()));
            writer.restore(item.workspaceId(), item.itemId());
        }
    }
}
