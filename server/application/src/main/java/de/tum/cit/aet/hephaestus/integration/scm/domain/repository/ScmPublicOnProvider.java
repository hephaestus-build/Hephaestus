package de.tum.cit.aet.hephaestus.integration.scm.domain.repository;

import de.tum.cit.aet.hephaestus.integration.core.item.ItemRepository;
import de.tum.cit.aet.hephaestus.integration.core.spi.PublicOnProvider;
import de.tum.cit.aet.hephaestus.integration.scm.domain.item.ScmItemEvents;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** A repository item is public when its repository is, by {@link Repository#isPublicOnProvider()}, on any provider. */
@Component
@RequiredArgsConstructor
class ScmPublicOnProvider implements PublicOnProvider {
    private final ItemRepository items;
    private final RepositoryObservationStore repositories;

    @Override
    @Transactional(readOnly = true)
    public boolean publicOnProvider(long workspaceId, long itemId) {
        var item = items.findByIdAndWorkspaceId(itemId, workspaceId).orElse(null);
        return item != null
                && ScmItemEvents.REPOSITORY.equals(item.getKind())
                && repositories.isPublic(item.getSourceId());
    }
}
