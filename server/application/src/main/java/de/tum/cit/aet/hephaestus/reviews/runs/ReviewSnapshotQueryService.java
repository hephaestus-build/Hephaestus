package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewSnapshot;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewSnapshotQuery;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Primary
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewSnapshotQueryService implements ReviewSnapshotQuery {
    private final ReviewRepository reviews;
    private final ProductItemQuery items;

    @Override
    @Transactional(readOnly = true)
    public Optional<AudienceFacts> audienceFacts(long workspaceId, UUID reviewId) {
        return reviews.findAudienceRow(workspaceId, reviewId)
                .flatMap(row -> items.find(workspaceId, row.itemId())
                        .map(item -> new AudienceFacts(row.kind(), row.origin(), item)));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<ReviewSnapshot> find(long workspaceId, UUID reviewId) {
        return reviews.findByIdAndWorkspaceId(reviewId, workspaceId)
                .flatMap(review -> items.find(workspaceId, review.getItemId()).map(item -> snapshot(review, item)));
    }

    /**
     * {@link #find}, also for a review whose item was removed. Only the end of such a review may use it, so the shared
     * query does not offer it.
     */
    @Transactional(readOnly = true)
    public Optional<ReviewSnapshot> findAlsoRemoved(long workspaceId, UUID reviewId) {
        return reviews.findByIdAndWorkspaceId(reviewId, workspaceId)
                .flatMap(review ->
                        items.findAlsoRemoved(workspaceId, review.getItemId()).map(item -> snapshot(review, item)));
    }

    private ReviewSnapshot snapshot(Review review, ItemRef item) {
        long workspaceId = review.getWorkspaceId();
        var eventId = review.getOrigin() == ReviewOrigin.EVENT ? review.getEventId() : null;
        return new ReviewSnapshot(
                review.getId(),
                workspaceId,
                item,
                review.getKind(),
                review.getItemVersion() == null
                        ? null
                        : new ItemVersion(review.getItemVersion(), review.getBaseVersion()),
                review.getOrigin(),
                review.getRolloutRevision(),
                eventId);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<KindAndOrigin> kindAndOrigin(long workspaceId, UUID reviewId) {
        return reviews.findByIdAndWorkspaceId(reviewId, workspaceId)
                .map(review -> new KindAndOrigin(review.getKind(), review.getOrigin()));
    }
}
