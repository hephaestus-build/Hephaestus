package de.tum.cit.aet.hephaestus.reviews.adapter;

import de.tum.cit.aet.hephaestus.reviews.review.ReviewScopeRepositoryRepository;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryStops;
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
