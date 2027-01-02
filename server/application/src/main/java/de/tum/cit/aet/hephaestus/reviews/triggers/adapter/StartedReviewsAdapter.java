package de.tum.cit.aet.hephaestus.reviews.triggers.adapter;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.StartedReviews;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewOccasionRepository;
import java.util.Collection;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
class StartedReviewsAdapter implements StartedReviews {
    private final OwnerScope owners;
    private final ReviewOccasionRepository occasions;

    @Override
    @Transactional(readOnly = true)
    public Set<Long> startedByEvent(long workspaceId, Collection<Long> itemIds) {
        if (itemIds.isEmpty()) return Set.of();
        owners.ofWorkspaceJob(workspaceId);
        return occasions.startedItems(workspaceId, itemIds.toArray(Long[]::new));
    }
}
