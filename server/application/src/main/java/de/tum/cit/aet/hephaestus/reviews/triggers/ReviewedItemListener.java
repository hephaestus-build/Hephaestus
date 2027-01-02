package de.tum.cit.aet.hephaestus.reviews.triggers;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewedItems;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewCompleted;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewSnapshotQuery;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
public class ReviewedItemListener {
    private final ReviewSnapshotQuery reviews;
    private final List<ReviewedItems> sources;
    private final OwnerScope owners;

    @ApplicationModuleListener
    public void onReviewCompleted(ReviewCompleted event) {
        if (sources.isEmpty()) return;
        owners.ofWorkspaceJob(event.workspaceId());
        var review = reviews.find(event.workspaceId(), event.reviewId()).orElse(null);
        if (review == null || review.version() == null) return;
        for (var source : sources) {
            try {
                source.reviewed(review.item(), review.version());
            } catch (ItemCaptureException unavailable) {
                // Leave an unreadable item unmarked so the source can offer it again.
            }
        }
    }
}
