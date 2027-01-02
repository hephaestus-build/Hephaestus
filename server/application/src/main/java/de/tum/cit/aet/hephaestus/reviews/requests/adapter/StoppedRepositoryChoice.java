package de.tum.cit.aet.hephaestus.reviews.requests.adapter;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryStops;
import de.tum.cit.aet.hephaestus.reviews.requests.ReviewScopeRepositoryRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** A repository that comes back is not reviewed as a selected one until an admin selects it again. */
@Component
@RequiredArgsConstructor
class StoppedRepositoryChoice implements RepositoryStops {
    private final ReviewScopeRepositoryRepository choices;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void stopped(long workspaceId, long repositoryItemId) {
        choices.forget(workspaceId, repositoryItemId);
    }
}
